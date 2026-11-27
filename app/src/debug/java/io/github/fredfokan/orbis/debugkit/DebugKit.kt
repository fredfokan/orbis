package io.github.fredfokan.orbis.debugkit

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.PixelCopy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Kit de debug (build debug uniquement) : petit serveur HTTP sur 127.0.0.1 qui permet,
 * depuis Termux/PRoot et sans Shizuku, de lire les logs de l'appli et de capturer son écran.
 *
 *   curl 127.0.0.1:8769/info
 *   curl 127.0.0.1:8769/logcat?lines=300
 *   curl 127.0.0.1:8769/crash            dernier plantage (enregistré au crash, servi au lancement suivant)
 *   curl -o shot.png 127.0.0.1:8769/screenshot
 *
 * Une appli ordinaire ne voit que ses propres logs et sa propre fenêtre : c'est la limite.
 */
object DebugKit {
    private const val TAG = "DebugKit"
    private lateinit var app: Application
    @Volatile private var resumed: Activity? = null
    private val main = Handler(Looper.getMainLooper())

    private val crashFile get() = File(app.filesDir, "debugkit_last_crash.txt")

    fun start(application: Application) {
        app = application
        installCrashHandler()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { resumed = a }
            override fun onActivityPaused(a: Activity) { if (resumed === a) resumed = null }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        val port = app.packageManager
            .getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
            .metaData?.getInt("debugkit.port", 8769) ?: 8769
        thread(name = "debugkit-server", isDaemon = true) { serve(port) }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                crashFile.writeText("${java.util.Date()} thread=${t.name}\n${Log.getStackTraceString(e)}")
            }
            previous?.uncaughtException(t, e)
        }
    }

    private fun serve(port: Int) {
        val server = try {
            ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            Log.e(TAG, "port $port indisponible", e); return
        }
        Log.i(TAG, "écoute sur 127.0.0.1:$port")
        while (true) {
            val s = runCatching { server.accept() }.getOrNull() ?: continue
            thread(isDaemon = true) { s.use { handle(it) } }
        }
    }

    private fun handle(s: Socket) {
        val requestLine = s.getInputStream().bufferedReader().readLine() ?: return
        val uri = Uri.parse("http://x" + requestLine.split(" ").getOrElse(1) { "/" })
        val out = s.getOutputStream()
        try {
            when (uri.path) {
                "/", "/info" -> text(out, info())
                "/logcat" -> text(out, logcat(uri.getQueryParameter("lines")?.toIntOrNull() ?: 500))
                "/crash" -> text(out, if (crashFile.exists()) crashFile.readText() else "aucun plantage enregistré\n")
                "/screenshot" -> {
                    val png = screenshot()
                    if (png == null) text(out, "pas d'activité visible (appli au premier plan ?)\n", 503)
                    else respond(out, 200, "image/png", png)
                }
                else -> text(out, "inconnu : ${uri.path}\n/info /logcat?lines=N /crash /screenshot\n", 404)
            }
        } catch (e: Exception) {
            text(out, Log.getStackTraceString(e), 500)
        }
    }

    private fun info(): String {
        val pi = app.packageManager.getPackageInfo(app.packageName, 0)
        return "package=${app.packageName}\nversion=${pi.versionName}\npid=${Process.myPid()}\n" +
            "activité=${resumed?.javaClass?.name ?: "aucune au premier plan"}\n" +
            "crash_enregistré=${crashFile.exists()}\n"
    }

    // Sans permission particulière, logcat ne renvoie que les lignes de notre propre uid
    // (y compris celles d'un processus précédent qui a planté).
    private fun logcat(lines: Int): String {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", lines.toString())
            .redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().also { p.waitFor(5, TimeUnit.SECONDS) }
    }

    private fun screenshot(): ByteArray? {
        val activity = resumed ?: return null
        val view = activity.window.decorView
        if (view.width == 0 || view.height == 0) return null
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var ok = false
        main.post {
            runCatching {
                PixelCopy.request(activity.window, bmp, { r -> ok = r == PixelCopy.SUCCESS; done.countDown() }, main)
            }.onFailure { done.countDown() }
        }
        if (!done.await(5, TimeUnit.SECONDS) || !ok) return null
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun text(out: OutputStream, body: String, code: Int = 200) =
        respond(out, code, "text/plain; charset=utf-8", body.toByteArray())

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        out.write("HTTP/1.0 $code X\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body)
        out.flush()
    }
}

/** Démarre [DebugKit] au lancement du processus, sans toucher au code de l'appli. */
class DebugKitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        DebugKit.start(context!!.applicationContext as Application)
        return true
    }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = 0
}
