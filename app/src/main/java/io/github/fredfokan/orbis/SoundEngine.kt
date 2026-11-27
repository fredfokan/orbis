package io.github.fredfokan.orbis

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthé procédural, sans aucun fichier audio : un bourdonnement spatial continu
 * et des impacts (grondement + souffle) dont la force suit l'énergie de la collision.
 */
class SoundEngine {
    private val rate = 44100
    private val events = ConcurrentLinkedQueue<FloatArray>()
    @Volatile var enabled = true
    @Volatile private var running = false
    @Volatile var activity = 0f // 0..1, anime le bourdonnement
    private var thread: Thread? = null

    private class Voice(val kind: Int, val intensity: Float) {
        var t = 0f
        var phase = 0.0
        var lp = 0f
    }

    /** kind 0 = impact, 1 = lancement (bip), 2 = supernova */
    fun trigger(kind: Int, intensity: Float) {
        if (enabled && running && events.size < 16) events.add(floatArrayOf(kind.toFloat(), intensity))
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "orbis-audio").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(300)
        thread = null
        events.clear()
    }

    private fun loop() {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minBuf, 4096 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) { running = false; return }
        track.play()
        val n = 512
        val buf = FloatArray(n)
        val voices = ArrayList<Voice>()
        val rnd = Random(3)
        var t = 0.0
        val dt = 1.0 / rate
        var noiseLp = 0f
        var noiseLp2 = 0f
        var gain = 0f
        var act = 0f
        while (running) {
            while (true) {
                val e = events.poll() ?: break
                if (voices.size < 8) voices.add(Voice(e[0].toInt(), e[1]))
            }
            val target = if (enabled) 1f else 0f
            for (i in 0 until n) {
                gain += (target - gain) * 0.0005f
                act += (activity - act) * 0.00002f
                // bourdonnement : deux graves désaccordés + souffle filtré, lente respiration
                val lfo = 0.6 + 0.4 * sin(2 * PI * 0.07 * t)
                var s = (0.05 * sin(2 * PI * 55.0 * t) + 0.04 * sin(2 * PI * 82.6 * t + 1.3 * sin(2 * PI * 0.11 * t)) +
                    0.02 * sin(2 * PI * 110.3 * t)).toFloat() * lfo.toFloat() * (0.6f + 0.6f * act)
                val wn = rnd.nextFloat() * 2f - 1f
                noiseLp += (wn - noiseLp) * 0.02f
                noiseLp2 += (noiseLp - noiseLp2) * 0.05f
                s += noiseLp2 * 0.25f * (0.5f + act)
                // voix d'impact
                var k = 0
                while (k < voices.size) {
                    val v = voices[k]
                    val tt = v.t
                    val out: Float
                    when (v.kind) {
                        1 -> { // bip de lancement : glissando montant court
                            val f = 520.0 + 1400.0 * tt / 0.09
                            v.phase += 2 * PI * f * dt
                            out = (sin(v.phase) * exp(-tt / 0.035)).toFloat() * 0.10f
                            if (tt > 0.12f) { voices.removeAt(k); continue }
                        }
                        else -> {
                            val big = v.kind == 2
                            val tau = if (big) 2.6f else 0.12f + 0.7f * v.intensity
                            val f0 = if (big) 70.0 else 150.0 - 90.0 * v.intensity
                            val f = f0 * (0.45 + 0.55 * exp(-tt / (tau * 0.5)))
                            v.phase += 2 * PI * f * dt
                            val nz = rnd.nextFloat() * 2f - 1f
                            v.lp += (nz - v.lp) * (if (big) 0.06f else 0.12f)
                            val env = exp(-tt / tau).toFloat() * (1f - exp(-tt / 0.004f).toFloat())
                            val amp = if (big) 0.9f else 0.15f + 0.6f * v.intensity
                            out = (sin(v.phase).toFloat() * 0.7f + v.lp * 1.6f) * env * amp
                            if (tt > tau * 6f) { voices.removeAt(k); continue }
                        }
                    }
                    s += out
                    v.t += dt.toFloat()
                    k++
                }
                // limiteur doux
                val y = s * gain
                buf[i] = y / (1f + kotlin.math.abs(y))
                t += dt
            }
            track.write(buf, 0, n, AudioTrack.WRITE_BLOCKING)
        }
        track.stop()
        track.release()
    }
}
