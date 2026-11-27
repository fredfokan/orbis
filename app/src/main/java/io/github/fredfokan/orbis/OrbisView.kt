package io.github.fredfokan.orbis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

enum class Tool(val label: String) {
    ROCK("ASTÉROÏDE"), PLANET("PLANÈTE"), GIANT("GÉANTE"), STAR("ÉTOILE"), HOLE("TROU NOIR"), CLOUD("NUAGE")
}

data class Stats(
    val bodies: Int, val dust: Int, val fps: Int, val simTime: Float, val merges: Int, val novas: Int,
    val autoCam: Boolean, val selKind: String?, val selMass: Float, val selSpeed: Float, val selRadius: Float, val selId: Int,
)

class OrbisView(context: Context, private val demo: Boolean = false) : View(context), SensorEventListener {
    val sim = Sim()
    val rd = Renderer(resources.displayMetrics.density)
    private val dp = resources.displayMetrics.density
    private val rnd = Random(System.nanoTime())

    var timeScale = 1f
    var paused = false
    var follow = true
    var haptics = true
    var tool = Tool.PLANET
    var selectedId = -1
        private set
    var onStats: ((Stats) -> Unit)? = null
    var sound: SoundEngine? = null
    private var excitement = 0f
    /** Ralenti cinématique (secondes réelles restantes) après une supernova. */
    private var slowMo = 0f
    private fun excite(i: Float) { excitement = min(1f, excitement + i * 0.5f) }
    var presetKey = "collision"; private set

    private var pendingPreset: Preset? = null
    private var lastNs = 0L
    private var simNs = 0L
    private var drawNs = 0L
    private var prof = 0
    private val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private var lastSteps = 0
    private var frames = 0
    private var fps = 0
    private var fpsClock = 0L
    private var statsClock = 0L
    private var cullClock = 0f
    private var targetZoom = -1f
    private var selLastX = 0f
    private var selLastY = 0f

    // démo (économiseur d'écran)
    private var demoClock = 0f
    private var demoIndex = 0
    private val demoOrder = listOf("collision", "galaxie", "huit", "effondrement", "solaire", "binaire", "accretion")

    init {
        isClickable = true
        sim.onImpact = { i -> buzz(i); sound?.trigger(0, i); excite(i) }
        sim.onNova = { buzz(1f); sound?.trigger(2, 1f); excite(1f); slowMo = 3f }
        keepScreenOn = true
    }

    // ---------- scénarios et caméra ----------

    fun loadPreset(key: String) {
        val p = Presets.byKey(key)
        presetKey = p.key
        if (width == 0) { pendingPreset = p; return }
        sim.clear()
        p.build(sim)
        selectedId = -1; follow = true; fitClock = 99f
        rd.cx = 0f; rd.cy = 0f
        rd.zoom = min(width, height) / (2f * p.viewRadius) * 0.55f
        targetZoom = min(width, height) / (2f * p.viewRadius)
        demoClock = 0f
    }

    fun clearAll() {
        sim.clear(); selectedId = -1; presetKey = "vide"
    }

    private val fitXs = FloatArray(Sim.CAP + 700)
    private val fitYs = FloatArray(Sim.CAP + 700)
    private val fit = FloatArray(3)

    /**
     * Calcule le cadrage (centre + zoom) : la masse de poussières (sans les 3 % extrêmes)
     * + tous les corps encore liés gravitationnellement au système (les fugitifs sont ignorés).
     */
    private fun computeFit(out: FloatArray): Boolean {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var any = false
        var M = 0f; var cx = 0f; var cy = 0f; var cvx = 0f; var cvy = 0f
        for (i in 0 until sim.n) { val m = sim.m[i]; M += m; cx += sim.x[i] * m; cy += sim.y[i] * m; cvx += sim.vx[i] * m; cvy += sim.vy[i] * m }
        if (M > 0f) { cx /= M; cy /= M; cvx /= M; cvy /= M }
        fun bound(x: Float, y: Float, vx: Float, vy: Float, selfM: Float): Boolean {
            if (M <= 0f) return true
            val ddx = x - cx; val ddy = y - cy
            val d = sqrt(ddx * ddx + ddy * ddy).coerceAtLeast(1f)
            val ux = vx - cvx; val uy = vy - cvy
            return 0.5f * (ux * ux + uy * uy) < Sim.G * (M - selfM) / d
        }
        if (sim.dn > 0) {
            var c = 0
            val stepD = max(1, sim.dn / 600)
            var k = 0
            while (k < sim.dn && c < fitXs.size) {
                if (bound(sim.dx[k], sim.dy[k], sim.dvx[k], sim.dvy[k], 0f)) { fitXs[c] = sim.dx[k]; fitYs[c] = sim.dy[k]; c++ }
                k += stepD
            }
            if (c > 0) {
                java.util.Arrays.sort(fitXs, 0, c); java.util.Arrays.sort(fitYs, 0, c)
                val lo = (c * 0.03f).toInt(); val hi = max(lo, (c * 0.97f).toInt() - 1).coerceAtMost(c - 1)
                minX = fitXs[lo]; maxX = fitXs[hi]; minY = fitYs[lo]; maxY = fitYs[hi]; any = true
            }
        }
        for (i in 0 until sim.n) {
            if (!bound(sim.x[i], sim.y[i], sim.vx[i], sim.vy[i], sim.m[i]) && sim.m[i] < M * 0.2f) continue
            val r = sim.r[i]
            minX = min(minX, sim.x[i] - r); maxX = max(maxX, sim.x[i] + r)
            minY = min(minY, sim.y[i] - r); maxY = max(maxY, sim.y[i] + r)
            any = true
        }
        if (!any) return false
        out[0] = (minX + maxX) / 2; out[1] = (minY + maxY) / 2
        val ext = max((maxX - minX + 200f) / width, (maxY - minY + 200f) / (height * 0.68f))
        out[2] = (0.92f / ext).coerceIn(0.03f, 4f)
        return true
    }

    /** Recadre la caméra pour tout englober et réactive la caméra automatique. */
    fun fitView() {
        selectedId = -1
        follow = true
        if (computeFit(fit)) { targetZoom = -1f; fitClock = 99f }
        else { rd.cx = 0f; rd.cy = 0f; targetZoom = min(width, height) / 1400f }
    }

    fun select(bodyId: Int) { selectedId = bodyId }

    /** Rend la scène actuelle dans une image (sans l'interface) et l'enregistre dans Images/Orbis. */
    fun capture(): Boolean {
        if (width == 0) return false
        val bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        rd.draw(c, sim, SystemClock.uptimeMillis() / 1000f)
        drawSelection(c)
        rd.drawPost(c)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textSize = 16f * dp
            color = Color.argb(200, 0, 240, 255)
        }
        c.drawText("ORBIS // ${Presets.byKey(presetKey).title}", 16f * dp, height - 20f * dp, p)
        val name = "orbis_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".png"
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Orbis")
        }
        val cr = context.contentResolver
        val uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return runCatching {
            cr.openOutputStream(uri)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle(); true
        }.getOrDefault(false)
    }

    // ---------- boucle ----------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        rd.resize(w, h)
        pendingPreset?.let { pendingPreset = null; loadPreset(it.key) }
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 1f / 60f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.05f)
        lastNs = now

        val t0 = System.nanoTime()
        val slow = if (slowMo > 1f) 0.12f else 0.12f + 0.88f * (1f - slowMo.coerceAtLeast(0f))
        if (slowMo > 0f) slowMo -= dt
        if (!paused) advance(dt * timeScale * slow)
        val t1 = System.nanoTime()
        sim.tickFx(dt)
        excitement *= (1f - dt * 0.25f)
        sound?.activity = 0.25f + 0.75f * excitement
        if (spraying) spray(dt)
        if (demo) demoTick(dt)
        updateCamera(dt)

        rd.draw(c, sim, SystemClock.uptimeMillis() / 1000f)
        if (aiming) drawAim(c)
        drawSelection(c)
        rd.drawPost(c)
        if (demo) drawClock(c)
        val t2 = System.nanoTime()
        simNs += t1 - t0; drawNs += t2 - t1; prof++
        if (prof == 600 && debuggable) {
            android.util.Log.d("Orbis", "sim ${simNs / prof / 1000} µs  rendu ${drawNs / prof / 1000} µs  n=${sim.n} dn=${sim.dn} pas=$lastSteps")
        }
        if (prof >= 600) { simNs = 0; drawNs = 0; prof = 0 }

        frames++
        val ms = SystemClock.uptimeMillis()
        if (ms - fpsClock >= 1000) { fps = frames; frames = 0; fpsClock = ms }
        if (ms - statsClock >= 200) { statsClock = ms; publishStats() }
        postInvalidateOnAnimation()
    }

    private fun advance(simDt: Float) {
        val maxStep = 0.004f
        var steps = ceil(simDt / maxStep).toInt().coerceAtLeast(1)
        val budget = 2_400_000
        val maxSteps = max(1, budget / sim.stepCost())
        if (steps > maxSteps) steps = maxSteps
        val h = min(simDt / steps, 0.008f)
        lastSteps = steps
        repeat(steps) { sim.step(h) }
        cullClock += simDt
        if (cullClock > 1f) { cullClock = 0f; sim.cull(30000f) }
    }

    private var fitClock = 0f
    private val com = FloatArray(2)
    private var hasFit = false
    private fun updateCamera(dt: Float) {
        if (targetZoom > 0f) {
            val k = min(1f, dt * 3f)
            rd.zoom += (targetZoom - rd.zoom) * k
            if (abs(targetZoom - rd.zoom) < rd.zoom * 0.002f) { rd.zoom = targetZoom; targetZoom = -1f }
        }
        if (selectedId >= 0) {
            var i = sim.indexOf(selectedId)
            if (i < 0) {
                // le corps suivi a fusionné : on suit le survivant
                var best = -1; var bd = Float.MAX_VALUE
                for (j in 0 until sim.n) {
                    val d = hypot(sim.x[j] - selLastX, sim.y[j] - selLastY) - sim.r[j]
                    if (d < bd) { bd = d; best = j }
                }
                if (best >= 0 && bd < 200f) { selectedId = sim.id[best]; i = best } else selectedId = -1
            }
            if (i >= 0) {
                selLastX = sim.x[i]; selLastY = sim.y[i]
                val k = min(1f, dt * 5f)
                rd.cx += (sim.x[i] - rd.cx) * k; rd.cy += (sim.y[i] - rd.cy) * k
            }
        } else if (follow && targetZoom < 0f) {
            fitClock += dt
            if (fitClock > 0.3f) { fitClock = 0f; hasFit = computeFit(fit) }
            if (hasFit) {
                val k = min(1f, dt * 0.9f)
                rd.cx += (fit[0] - rd.cx) * k; rd.cy += (fit[1] - rd.cy) * k
                // zoom en logarithmique : aussi doux en zoomant qu'en dézoomant
                rd.zoom *= kotlin.math.exp((kotlin.math.ln(fit[2]) - kotlin.math.ln(rd.zoom)) * k * 0.6f)
            }
        }
    }

    private var nextEvent = 20f
    private fun demoTick(dt: Float) {
        demoClock += dt
        if (demoClock > 90f) {
            demoIndex = (demoIndex + 1) % demoOrder.size
            loadPreset(demoOrder[demoIndex])
            nextEvent = 20f
        }
        // de temps en temps, un intrus traverse la scène
        if (demoClock > nextEvent) {
            nextEvent = demoClock + 18f + rnd.nextFloat() * 14f
            sim.centerOfMass(com)
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val R = max(width, height) / rd.zoom * 0.6f
            val px = com[0] + cos(a) * R; val py = com[1] + sin(a) * R
            var M = 0f
            for (i in 0 until sim.n) M += sim.m[i]
            val sp = sqrt(2f * Sim.G * max(M, 1000f) / R) * (0.9f + rnd.nextFloat() * 0.4f)
            val off = (rnd.nextFloat() - 0.5f) * 0.9f
            val mass = when (rnd.nextInt(4)) { 0 -> 5000f + rnd.nextFloat() * 6000f; 1 -> 300f; else -> 20f }
            sim.add(px, py, -cos(a + off) * sp, -sin(a + off) * sp, mass)
        }
    }

    private val clockPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textSize = 44f * dp
            color = Color.argb(150, 0, 240, 255)
            setShadowLayer(14f * dp, 0f, 0f, Color.argb(200, 0, 240, 255))
        }
    }
    private val clockSub by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL); textSize = 13f * dp
            color = Color.argb(140, 255, 43, 214)
        }
    }
    private fun drawClock(c: Canvas) {
        val now = java.util.Date()
        val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE).format(now)
        val day = java.text.SimpleDateFormat("EEEE d MMMM", java.util.Locale.FRANCE).format(now).uppercase(java.util.Locale.FRANCE)
        // dérive lente pour ne pas marquer l'écran
        val t = SystemClock.uptimeMillis() / 60000f
        val sub = "$day  //  ${Presets.byKey(presetKey).title}"
        val maxX = max(16f * dp, width - 16f * dp - max(clockPaint.measureText(hm), clockSub.measureText(sub)))
        val x = 16f * dp + (sin(t * 0.7f) * 0.5f + 0.5f) * (maxX - 16f * dp)
        val y = height - 60f * dp - (cos(t * 0.5f) * 0.5f + 0.5f) * height * 0.25f
        c.drawText(hm, x, y, clockPaint)
        c.drawText(sub, x + 2f * dp, y + 22f * dp, clockSub)
    }

    fun startDemo() {
        demoIndex = 0
        loadPreset(demoOrder[0])
    }

    private fun publishStats() {
        val cb = onStats ?: return
        val i = if (selectedId >= 0) sim.indexOf(selectedId) else -1
        cb(
            Stats(
                sim.n, sim.dn, fps, sim.time, sim.mergeCount, sim.novaCount, follow,
                if (i >= 0) Kind.label(sim.kind[i]) else null,
                if (i >= 0) sim.m[i] else 0f,
                if (i >= 0) hypot(sim.vx[i], sim.vy[i]) else 0f,
                if (i >= 0) sim.r[i] else 0f,
                if (i >= 0) sim.id[i] else -1,
            )
        )
    }

    // ---------- vibrations ----------

    private val vibrator: Vibrator? by lazy {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    }
    private var lastBuzz = 0L
    private fun buzz(intensity: Float) {
        if (!haptics || demo || intensity < 0.12f) return
        val now = SystemClock.uptimeMillis()
        if (now - lastBuzz < 70) return
        lastBuzz = now
        runCatching {
            vibrator?.vibrate(VibrationEffect.createOneShot((8 + 55 * intensity).toLong(), (30 + 225 * intensity).toInt().coerceIn(1, 255)))
        }
    }

    // ---------- capteur : parallaxe du fond ----------

    private var sensors: SensorManager? = null
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        lastNs = 0L
    }

    override fun onDetachedFromWindow() {
        sensors?.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val tx = (-e.values[0] / 9.81f).coerceIn(-1f, 1f)
        val ty = (e.values[1] / 9.81f - 0.6f).coerceIn(-1f, 1f)
        rd.tiltX += (tx - rd.tiltX) * 0.08f
        rd.tiltY += (ty - rd.tiltY) * 0.08f
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    // ---------- toucher ----------

    private var downX = 0f; private var downY = 0f; private var downT = 0L
    private var curX = 0f; private var curY = 0f
    private var aiming = false
    private var spraying = false
    private var multi = false
    private var prevSpan = -1f
    private var prevFx = 0f; private var prevFy = 0f
    private val slop = 10f * resources.displayMetrics.density

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (demo) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; curX = e.x; curY = e.y; downT = SystemClock.uptimeMillis()
                aiming = false; spraying = false; multi = false; prevSpan = -1f
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                multi = true; aiming = false; spraying = false; prevSpan = -1f
            }
            MotionEvent.ACTION_MOVE -> {
                if (multi) {
                    if (e.pointerCount >= 2) pinch(e)
                } else {
                    curX = e.x; curY = e.y
                    if (!aiming && !spraying && hypot(curX - downX, curY - downY) > slop) {
                        if (tool == Tool.CLOUD) spraying = true else aiming = true
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!multi) {
                    when {
                        aiming -> launch()
                        spraying -> {}
                        SystemClock.uptimeMillis() - downT < 450 -> tap(e.x, e.y)
                    }
                }
                aiming = false; spraying = false; multi = false
            }
            MotionEvent.ACTION_CANCEL -> { aiming = false; spraying = false; multi = false }
        }
        return true
    }

    private fun pinch(e: MotionEvent) {
        // on ignore le doigt qui se lève pendant un POINTER_UP
        val fx = (e.getX(0) + e.getX(1)) / 2; val fy = (e.getY(0) + e.getY(1)) / 2
        val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
        if (prevSpan > 0f) {
            targetZoom = -1f
            // point du monde sous le centre du pincement avant zoom
            val wx = rd.wx(prevFx); val wy = rd.wy(prevFy)
            rd.zoom = (rd.zoom * span / prevSpan).coerceIn(0.02f, 12f)
            // on garde ce point sous le nouveau centre des doigts (zoom + déplacement)
            rd.cx = wx - (fx - width * 0.5f) / rd.zoom
            rd.cy = wy - (fy - height * 0.5f) / rd.zoom
            follow = false
            if (hypot(fx - prevFx, fy - prevFy) > 2f) selectedId = -1
        }
        prevSpan = span; prevFx = fx; prevFy = fy
    }

    private fun toolMass(): Float = when (tool) {
        Tool.ROCK -> 0.4f + rnd.nextFloat() * 2.2f
        Tool.PLANET -> 4f + rnd.nextFloat() * rnd.nextFloat() * 60f
        Tool.GIANT -> 140f + rnd.nextFloat() * 700f
        Tool.STAR -> 4000f + rnd.nextFloat() * rnd.nextFloat() * 30000f
        Tool.HOLE -> 25000f + rnd.nextFloat() * 15000f
        Tool.CLOUD -> 0f
    }

    private fun toolKind() = if (tool == Tool.HOLE) Kind.HOLE else -1

    private fun tap(px: Float, py: Float) {
        // touche un corps ? → sélection
        var best = -1; var bd = Float.MAX_VALUE
        for (i in 0 until sim.n) {
            val d = hypot(rd.sx(sim.x[i]) - px, rd.sy(sim.y[i]) - py) - max(sim.r[i] * rd.zoom, 6f * dp)
            if (d < bd) { bd = d; best = i }
        }
        if (best >= 0 && bd < 22f * dp) {
            selectedId = sim.id[best]; selLastX = sim.x[best]; selLastY = sim.y[best]
            return
        }
        if (selectedId >= 0) { selectedId = -1; return }
        // sinon : mise en orbite automatique autour de l'astre dominant
        val wx = rd.wx(px); val wy = rd.wy(py)
        if (tool == Tool.CLOUD) { burst(wx, wy, 220); return }
        val v = FloatArray(2)
        val dom = sim.dominant(wx, wy)
        if (dom >= 0 && hypot(sim.x[dom] - wx, sim.y[dom] - wy) > sim.r[dom] * 1.2f) sim.orbitVelocity(dom, wx, wy, v)
        sim.add(wx, wy, v[0], v[1], toolMass(), toolKind())
        sim.flashes.add(Sim.Flash(wx, wy, 14f / rd.zoom, Renderer.NEON_CYAN, 0.45f, true))
        sound?.trigger(1, 0.3f)
    }

    private fun launchVelocity(out: FloatArray) {
        out[0] = (downX - curX) / rd.zoom * 2.4f
        out[1] = (downY - curY) / rd.zoom * 2.4f
    }

    private fun launch() {
        val v = FloatArray(2); launchVelocity(v)
        val wx = rd.wx(downX); val wy = rd.wy(downY)
        val i = sim.add(wx, wy, v[0], v[1], toolMass(), toolKind())
        if (i >= 0) sim.flashes.add(Sim.Flash(wx, wy, 18f / rd.zoom, Renderer.NEON_MAGENTA, 0.5f, true))
        buzz(0.2f)
        sound?.trigger(1, 0.5f)
    }

    private var sprayHue = 0
    private fun spray(dt: Float) {
        val count = (dt * 900).toInt().coerceIn(4, 40)
        val wx = rd.wx(curX); val wy = rd.wy(curY)
        emitCloud(wx, wy, count, 22f * dp / rd.zoom)
    }

    private fun burst(wx: Float, wy: Float, count: Int) = emitCloud(wx, wy, count, 40f * dp / rd.zoom)

    private fun emitCloud(wx: Float, wy: Float, count: Int, spread: Float) {
        val v = FloatArray(2)
        val dom = sim.dominant(wx, wy)
        sprayHue = (sprayHue + 1) % 400
        val c = intArrayOf(0, 2, 1, 3, 5)[sprayHue / 80]
        for (q in 0 until count) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val rr = sqrt(rnd.nextFloat()) * spread
            val px = wx + cos(a) * rr; val py = wy + sin(a) * rr
            if (dom >= 0) sim.orbitVelocity(dom, px, py, v) else { v[0] = 0f; v[1] = 0f }
            val j = 0.04f
            sim.addDust(px, py, v[0] * (1 + (rnd.nextFloat() - 0.5f) * j), v[1] * (1 + (rnd.nextFloat() - 0.5f) * j), c)
        }
    }

    // ---------- superpositions ----------

    private val pred = FloatArray(600)
    private val aimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * dp; color = Color.argb(230, 255, 43, 214)
        pathEffect = DashPathEffect(floatArrayOf(8f * dp, 6f * dp), 0f)
    }
    private val predPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dp }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textSize = 12f * dp
        color = Color.rgb(0, 240, 255)
    }

    private fun drawAim(c: Canvas) {
        val v = FloatArray(2); launchVelocity(v)
        val wx = rd.wx(downX); val wy = rd.wy(downY)
        val kind = if (tool == Tool.HOLE) Kind.HOLE else Kind.forMass(toolPreviewMass())
        val r = Sim.radius(kind, toolPreviewMass())
        val np = sim.predict(wx, wy, v[0], v[1], r, 420, 0.008f, 3, pred)
        // trajectoire prévue en pointillés qui s'estompent
        predPaint.strokeWidth = 3f * dp
        for (q in 0 until np) {
            val a = (220 * (1f - q.toFloat() / np)).toInt()
            predPaint.color = Color.argb(a, 0, 240, 255)
            if (q % 2 == 0) c.drawPoint(rd.sx(pred[q * 2]), rd.sy(pred[q * 2 + 1]), predPaint)
        }
        if (np > 0 && np < 140) {
            // impact prévu
            val ix = rd.sx(pred[(np - 1) * 2]); val iy = rd.sy(pred[(np - 1) * 2 + 1])
            ghostPaint.color = Color.argb(220, 255, 220, 60)
            c.drawCircle(ix, iy, 9f * dp, ghostPaint)
            c.drawText("IMPACT", ix + 12f * dp, iy - 8f * dp, text)
        }
        c.drawLine(downX, downY, curX, curY, aimPaint)
        ghostPaint.color = Color.argb(240, 0, 240, 255)
        c.drawCircle(downX, downY, max(r * rd.zoom, 5f * dp), ghostPaint)
        val speed = hypot(v[0], v[1])
        c.drawText("v=${speed.toInt()}", curX + 14f * dp, curY + 4f * dp, text)
    }

    private fun toolPreviewMass() = when (tool) {
        Tool.ROCK -> 1.5f; Tool.PLANET -> 20f; Tool.GIANT -> 400f; Tool.STAR -> 9000f; Tool.HOLE -> 30000f; Tool.CLOUD -> 1f
    }

    private val bracket = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dp }
    private fun drawSelection(c: Canvas) {
        if (selectedId < 0) return
        val i = sim.indexOf(selectedId); if (i < 0) return
        val x = rd.sx(sim.x[i]); val y = rd.sy(sim.y[i])
        val R = max(sim.r[i] * rd.zoom, 6f * dp) + 10f * dp
        val t = SystemClock.uptimeMillis() / 1000f
        val pulse = 1f + 0.08f * sin(t * 5f)
        val s = R * pulse; val l = 9f * dp
        bracket.color = Color.argb(240, 0, 240, 255)
        for (sxn in intArrayOf(-1, 1)) for (syn in intArrayOf(-1, 1)) {
            val cx = x + sxn * s; val cy = y + syn * s
            c.drawLine(cx, cy, cx - sxn * l, cy, bracket)
            c.drawLine(cx, cy, cx, cy - syn * l, bracket)
        }
        // vecteur vitesse
        bracket.color = Color.argb(200, 255, 43, 214)
        val vx = sim.vx[i]; val vy = sim.vy[i]
        val sp = hypot(vx, vy)
        if (sp > 1f) {
            val L = min(90f * dp, sp * 0.25f * dp)
            c.drawLine(x, y, x + vx / sp * L, y + vy / sp * L, bracket)
        }
        c.drawText("#${sim.id[i]} ${Kind.label(sim.kind[i])}", x + s + 6f * dp, y - s, text)
    }
}
