package io.github.fredfokan.orbis

import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Types d'astres. Le type d'un corps découle de sa masse, sauf pour les trous noirs. */
object Kind {
    const val ROCK = 0
    const val PLANET = 1
    const val GIANT = 2
    const val STAR = 3
    const val HOLE = 4

    fun forMass(m: Float) = when {
        m < 3f -> ROCK
        m < 100f -> PLANET
        m < 3000f -> GIANT
        else -> STAR
    }

    fun label(k: Int) = when (k) {
        ROCK -> "ASTÉROÏDE"
        PLANET -> "PLANÈTE"
        GIANT -> "GÉANTE GAZEUSE"
        STAR -> "ÉTOILE"
        else -> "TROU NOIR"
    }
}

/**
 * Simulation gravitationnelle à N corps (intégrateur saute-mouton, gravité adoucie),
 * avec fusions, supernovas et un nuage de « poussières » : particules sans masse qui
 * ne ressentent que la gravité des corps (c'est ce qui permet des galaxies de milliers
 * d'étoiles à 60 images/s).
 */
class Sim {
    companion object {
        const val CAP = 320
        const val DUST_CAP = 7000
        const val TRAIL = 96
        const val TRAIL_DT = 0.05f
        const val G = 4000f
        const val EPS2 = 30f
        const val NOVA_MASS = 60000f
        const val DUST_COLORS = 8

        fun radius(kind: Int, m: Float): Float = when (kind) {
            Kind.ROCK -> 1.6f + 1.6f * cbrt(m)
            Kind.PLANET -> 2.6f * cbrt(m) + 2f
            Kind.GIANT -> 3.6f * cbrt(m)
            Kind.STAR -> 14f + 1.5f * cbrt(m)
            else -> 5f + 0.55f * cbrt(m)
        }

        /** Couleur d'une étoile selon sa masse : naine rouge → jaune → blanche → bleue. */
        fun starColor(m: Float): Int {
            val stops = floatArrayOf(3000f, 9000f, 25000f, 70000f)
            val cols = intArrayOf(0xFF6A3C, 0xFFC45A, 0xFFF6E6, 0x9CC4FF)
            if (m <= stops[0]) return cols[0]
            for (i in 1 until stops.size) {
                if (m <= stops[i]) return lerpColor(cols[i - 1], cols[i], (m - stops[i - 1]) / (stops[i] - stops[i - 1]))
            }
            return cols.last()
        }

        fun lerpColor(a: Int, b: Int, t: Float): Int {
            val u = t.coerceIn(0f, 1f)
            fun ch(s: Int) = (((a shr s) and 255) * (1 - u) + ((b shr s) and 255) * u).toInt() shl s
            return ch(16) or ch(8) or ch(0)
        }

        val PLANET_COLORS = intArrayOf(0x3EC9C1, 0xC8643C, 0x8FB4FF, 0xD9B46A, 0x7D6BFF, 0x5DBB63, 0xE07BB0, 0xB9C2C9)
        val GIANT_COLORS = intArrayOf(0xD9A86A, 0x9FD3E6, 0xE8C9A0, 0xC48DE0, 0x7FA4E8)
    }

    // ---- corps massifs (structure de tableaux : plus rapide que des objets) ----
    var n = 0; private set
    val x = FloatArray(CAP); val y = FloatArray(CAP)
    val vx = FloatArray(CAP); val vy = FloatArray(CAP)
    private val ax = FloatArray(CAP); private val ay = FloatArray(CAP)
    val m = FloatArray(CAP); val r = FloatArray(CAP)
    val kind = IntArray(CAP); val color = IntArray(CAP)
    val ringed = BooleanArray(CAP); val id = IntArray(CAP)
    private var nextId = 1
    private var accDirty = true

    // traînées : tampon circulaire par corps
    val tx = FloatArray(CAP * TRAIL); val ty = FloatArray(CAP * TRAIL)
    val tHead = IntArray(CAP); val tLen = IntArray(CAP)
    private var trailClock = 0f

    // ---- poussières ----
    var dn = 0; private set
    val dx = FloatArray(DUST_CAP); val dy = FloatArray(DUST_CAP)
    val dvx = FloatArray(DUST_CAP); val dvy = FloatArray(DUST_CAP)
    val dc = IntArray(DUST_CAP)
    /** Durée de vie restante en secondes ; négatif = permanent. */
    val dlife = FloatArray(DUST_CAP)

    // ---- événements visuels ----
    class Flash(val x: Float, val y: Float, val size: Float, val color: Int, val life: Float, val ring: Boolean) {
        var age = 0f
    }
    val flashes = ArrayList<Flash>()
    /** Appelé à chaque impact avec une intensité 0..1 (pour les vibrations / le son). */
    var onImpact: ((Float) -> Unit)? = null
    var onNova: (() -> Unit)? = null
    var novaCount = 0; private set
    var mergeCount = 0; private set

    var time = 0f; private set
    private val rnd = Random(System.nanoTime())

    fun clear() {
        n = 0; dn = 0; flashes.clear(); accDirty = true; time = 0f
    }

    fun add(px: Float, py: Float, pvx: Float, pvy: Float, mass: Float, forceKind: Int = -1, col: Int = -1): Int {
        if (n >= CAP) return -1
        val i = n++
        val k = if (forceKind >= 0) forceKind else Kind.forMass(mass)
        x[i] = px; y[i] = py; vx[i] = pvx; vy[i] = pvy; m[i] = mass; kind[i] = k
        r[i] = radius(k, mass)
        color[i] = when {
            col >= 0 -> col
            k == Kind.STAR -> starColor(mass)
            k == Kind.HOLE -> 0xFFA040
            k == Kind.GIANT -> GIANT_COLORS[rnd.nextInt(GIANT_COLORS.size)]
            k == Kind.PLANET -> PLANET_COLORS[rnd.nextInt(PLANET_COLORS.size)]
            else -> 0x9A948C
        }
        ringed[i] = k == Kind.GIANT && rnd.nextFloat() < 0.55f
        id[i] = nextId++
        tHead[i] = 0; tLen[i] = 0
        accDirty = true
        return i
    }

    fun addDust(px: Float, py: Float, pvx: Float, pvy: Float, c: Int, life: Float = -1f) {
        if (dn >= DUST_CAP) return
        val k = dn++
        dx[k] = px; dy[k] = py; dvx[k] = pvx; dvy[k] = pvy; dc[k] = c; dlife[k] = life
    }

    fun indexOf(bodyId: Int): Int {
        for (i in 0 until n) if (id[i] == bodyId) return i
        return -1
    }

    fun remove(i: Int) {
        val last = n - 1
        if (i != last) {
            x[i] = x[last]; y[i] = y[last]; vx[i] = vx[last]; vy[i] = vy[last]
            ax[i] = ax[last]; ay[i] = ay[last]; m[i] = m[last]; r[i] = r[last]
            kind[i] = kind[last]; color[i] = color[last]; ringed[i] = ringed[last]; id[i] = id[last]
            System.arraycopy(tx, last * TRAIL, tx, i * TRAIL, TRAIL)
            System.arraycopy(ty, last * TRAIL, ty, i * TRAIL, TRAIL)
            tHead[i] = tHead[last]; tLen[i] = tLen[last]
        }
        n--
        accDirty = true
    }

    private fun removeDust(k: Int) {
        val last = --dn
        if (k != last) {
            dx[k] = dx[last]; dy[k] = dy[last]; dvx[k] = dvx[last]; dvy[k] = dvy[last]
            dc[k] = dc[last]; dlife[k] = dlife[last]
        }
    }

    private fun computeAcc() {
        java.util.Arrays.fill(ax, 0, n, 0f)
        java.util.Arrays.fill(ay, 0, n, 0f)
        for (i in 0 until n) {
            val xi = x[i]; val yi = y[i]; val mi = m[i]
            var axi = 0f; var ayi = 0f
            for (j in i + 1 until n) {
                val ddx = x[j] - xi; val ddy = y[j] - yi
                val d2 = ddx * ddx + ddy * ddy + EPS2
                val f = G / (d2 * sqrt(d2))
                val fj = f * m[j]; val fi = f * mi
                axi += fj * ddx; ayi += fj * ddy
                ax[j] -= fi * ddx; ay[j] -= fi * ddy
            }
            ax[i] += axi; ay[i] += ayi
        }
        accDirty = false
    }

    /** Coût approximatif d'un pas, pour adapter le nombre de sous-pas au budget. */
    fun stepCost(): Int = n * n / 2 + dn * max(1, min(n, 24)) + 1

    /** Avance la simulation de [dt] secondes (un sous-pas). */
    fun step(dt: Float) {
        if (accDirty) computeAcc()
        val h = dt * 0.5f
        for (i in 0 until n) {
            vx[i] += ax[i] * h; vy[i] += ay[i] * h
            x[i] += vx[i] * dt; y[i] += vy[i] * dt
        }
        computeAcc()
        for (i in 0 until n) { vx[i] += ax[i] * h; vy[i] += ay[i] * h }
        collide()
        stepDust(dt)
        time += dt
        trailClock += dt
        if (trailClock >= TRAIL_DT) {
            trailClock -= TRAIL_DT
            for (i in 0 until n) {
                val hd = tHead[i]
                tx[i * TRAIL + hd] = x[i]; ty[i * TRAIL + hd] = y[i]
                tHead[i] = (hd + 1) % TRAIL
                if (tLen[i] < TRAIL) tLen[i]++
            }
        }
    }

    /** Avance aussi les effets visuels (en temps réel, pas en temps simulé). */
    fun tickFx(realDt: Float) {
        val it = flashes.iterator()
        while (it.hasNext()) { val f = it.next(); f.age += realDt; if (f.age >= f.life) it.remove() }
    }

    /** Corps assez massifs pour influencer les poussières (les autres sont négligeables). */
    private val attr = IntArray(24)
    private var an = 0
    private fun pickAttractors() {
        var maxM = 0f
        for (i in 0 until n) if (m[i] > maxM) maxM = m[i]
        val th = maxM * 0.001f
        an = 0
        for (i in 0 until n) {
            if (m[i] < th) continue
            if (an < attr.size) { attr[an++] = i; continue }
            var mi = 0
            for (q in 1 until an) if (m[attr[q]] < m[attr[mi]]) mi = q
            if (m[i] > m[attr[mi]]) attr[mi] = i
        }
    }

    private fun stepDust(dt: Float) {
        if (dn == 0) return
        pickAttractors()
        var k = 0
        while (k < dn) {
            var axk = 0f; var ayk = 0f
            val px = dx[k]; val py = dy[k]
            var eaten = false
            for (q in 0 until an) {
                val i = attr[q]
                val ddx = x[i] - px; val ddy = y[i] - py
                val dd = ddx * ddx + ddy * ddy
                val ri = r[i]
                if (dd < ri * ri && m[i] > 50f) { eaten = true; break }
                val d2 = dd + EPS2
                val f = G * m[i] / (d2 * sqrt(d2))
                axk += f * ddx; ayk += f * ddy
            }
            if (eaten) { removeDust(k); continue }
            dvx[k] += axk * dt; dvy[k] += ayk * dt
            dx[k] = px + dvx[k] * dt; dy[k] = py + dvy[k] * dt
            if (dlife[k] >= 0f) {
                dlife[k] -= dt
                if (dlife[k] <= 0f) { removeDust(k); continue }
            }
            k++
        }
    }

    private fun collide() {
        var i = 0
        while (i < n) {
            var j = i + 1
            var merged = false
            while (j < n) {
                val ddx = x[j] - x[i]; val ddy = y[j] - y[i]
                val rr = (r[i] + r[j]) * 0.85f
                if (ddx * ddx + ddy * ddy < rr * rr) {
                    merge(i, j)
                    merged = true
                    break
                }
                j++
            }
            if (!merged) i++
        }
    }

    private fun merge(a0: Int, b0: Int) {
        // le plus massif absorbe l'autre (un trou noir absorbe toujours)
        var a = a0; var b = b0
        val aHole = kind[a] == Kind.HOLE; val bHole = kind[b] == Kind.HOLE
        if ((bHole && !aHole) || (aHole == bHole && m[b] > m[a])) { a = b0; b = a0 }
        val ma = m[a]; val mb = m[b]; val M = ma + mb
        val rvx = vx[b] - vx[a]; val rvy = vy[b] - vy[a]
        val relV = sqrt(rvx * rvx + rvy * rvy)
        val nx = (x[a] * ma + x[b] * mb) / M; val ny = (y[a] * ma + y[b] * mb) / M
        vx[a] = (vx[a] * ma + vx[b] * mb) / M; vy[a] = (vy[a] * ma + vy[b] * mb) / M
        val fx = x[b]; val fy = y[b]
        x[a] = nx; y[a] = ny; m[a] = M
        val oldKind = kind[a]
        if (kind[a] != Kind.HOLE) {
            kind[a] = Kind.forMass(M)
            if (kind[a] == Kind.STAR) color[a] = starColor(M)
            else if (kind[a] == oldKind && kind[b] != Kind.STAR) color[a] = lerpColor(color[a], color[b], mb / M)
            else if (kind[a] != oldKind) color[a] = when (kind[a]) {
                Kind.GIANT -> GIANT_COLORS[(id[a] + id[b]) % GIANT_COLORS.size]
                Kind.PLANET -> PLANET_COLORS[(id[a] + id[b]) % PLANET_COLORS.size]
                else -> color[a]
            }
            if (kind[a] == Kind.GIANT && oldKind != Kind.GIANT) ringed[a] = rnd.nextFloat() < 0.5f
        }
        r[a] = radius(kind[a], M)
        val keepId = id[a]
        remove(b)
        val ai = indexOf(keepId)
        mergeCount++

        // éclat proportionnel à l'énergie de l'impact
        val energy = (mb * relV * relV).coerceAtLeast(1f)
        val intensity = ((kotlin.math.ln(energy) - 9f) / 10f).coerceIn(0.05f, 1f)
        val fcol = if (kind[ai] == Kind.HOLE) 0xFFB060 else if (kind[ai] == Kind.STAR) color[ai] else 0xFFD8A0
        flashes.add(Flash(fx, fy, r[ai] * (1.5f + 3f * intensity), fcol, 0.5f + 0.8f * intensity, intensity > 0.3f))
        // débris
        val debris = if (kind[ai] == Kind.HOLE) (mb / 4f).toInt().coerceIn(4, 60) else (intensity * 90).toInt()
        for (q in 0 until debris) {
            val ang = rnd.nextFloat() * 2f * PI.toFloat()
            val sp = (40f + rnd.nextFloat() * 220f) * (0.4f + intensity)
            addDust(fx, fy, vx[ai] + cos(ang) * sp, vy[ai] + sin(ang) * sp, 6 + rnd.nextInt(2), 1.5f + rnd.nextFloat() * 2.5f)
        }
        onImpact?.invoke(intensity)

        if (kind[ai] == Kind.STAR && m[ai] > NOVA_MASS) supernova(ai)
    }

    /** Une étoile trop massive explose et laisse un trou noir. */
    private fun supernova(i: Int) {
        novaCount++
        val cx = x[i]; val cy = y[i]
        flashes.add(Flash(cx, cy, r[i] * 14f, 0xFFFFFF, 3.2f, true))
        flashes.add(Flash(cx, cy, r[i] * 7f, 0x9CC4FF, 2.2f, true))
        val count = min(1600, DUST_CAP - dn)
        // éjecta au-delà de la vitesse de libération du futur trou noir (sinon tout y retombe)
        val vesc = sqrt(2f * G * m[i] * 0.45f / r[i])
        for (q in 0 until count) {
            val ang = rnd.nextFloat() * 2f * PI.toFloat()
            val sp = vesc * (1.02f + rnd.nextFloat() * rnd.nextFloat() * 0.9f)
            val c = if (q % 3 == 0) 7 else 4 + rnd.nextInt(3)
            addDust(cx + cos(ang) * r[i], cy + sin(ang) * r[i], vx[i] + cos(ang) * sp, vy[i] + sin(ang) * sp, c, 4f + rnd.nextFloat() * 8f)
        }
        m[i] *= 0.45f
        kind[i] = Kind.HOLE
        r[i] = radius(Kind.HOLE, m[i])
        color[i] = 0xFFA040
        accDirty = true
        onNova?.invoke()
    }

    /** Retire ce qui s'est échappé très loin du centre de masse (pour garder la simulation fluide). */
    fun cull(limit: Float) {
        var cx = 0f; var cy = 0f; var M = 0f
        for (i in 0 until n) { cx += x[i] * m[i]; cy += y[i] * m[i]; M += m[i] }
        if (M <= 0f) return
        cx /= M; cy /= M
        val l2 = limit * limit
        var i = 0
        while (i < n) {
            val ddx = x[i] - cx; val ddy = y[i] - cy
            if (ddx * ddx + ddy * ddy > l2) remove(i) else i++
        }
        var k = 0
        val dl2 = l2 * 0.5f
        while (k < dn) {
            val ddx = dx[k] - cx; val ddy = dy[k] - cy
            if (ddx * ddx + ddy * ddy > dl2) removeDust(k) else k++
        }
    }

    fun centerOfMass(out: FloatArray) {
        var cx = 0f; var cy = 0f; var M = 0f
        for (i in 0 until n) { cx += x[i] * m[i]; cy += y[i] * m[i]; M += m[i] }
        if (M > 0f) { out[0] = cx / M; out[1] = cy / M } else { out[0] = 0f; out[1] = 0f }
    }

    /** Index du corps qui domine gravitationnellement le point (px, py), ou -1. */
    fun dominant(px: Float, py: Float): Int {
        var best = -1; var bestF = 0f
        for (i in 0 until n) {
            val ddx = x[i] - px; val ddy = y[i] - py
            val f = m[i] / (ddx * ddx + ddy * ddy + EPS2)
            if (f > bestF) { bestF = f; best = i }
        }
        return best
    }

    /** Vitesse d'orbite circulaire autour du corps i, à la position (px, py), sens trigonométrique. */
    fun orbitVelocity(i: Int, px: Float, py: Float, out: FloatArray, clockwise: Boolean = false) {
        val ddx = px - x[i]; val ddy = py - y[i]
        val d = sqrt(ddx * ddx + ddy * ddy).coerceAtLeast(1f)
        val v = sqrt(G * m[i] / d)
        val s = if (clockwise) -1f else 1f
        out[0] = vx[i] - ddy / d * v * s
        out[1] = vy[i] + ddx / d * v * s
    }

    // ---- prédiction de trajectoire (pour le lance-pierre) ----
    private val px = FloatArray(48); private val py = FloatArray(48)
    private val pvx = FloatArray(48); private val pvy = FloatArray(48)
    private val pm = FloatArray(48); private val pr = FloatArray(48)

    /**
     * Simule une copie des corps les plus lourds + un corps fantôme, et remplit [out]
     * avec ses positions successives. Renvoie le nombre de points (s'arrête à l'impact).
     */
    fun predict(gx: Float, gy: Float, gvx: Float, gvy: Float, gr: Float, steps: Int, dt: Float, every: Int, out: FloatArray): Int {
        // garder les 47 corps les plus massifs
        var c = 0
        if (n <= 47) {
            for (i in 0 until n) { px[c] = x[i]; py[c] = y[i]; pvx[c] = vx[i]; pvy[c] = vy[i]; pm[c] = m[i]; pr[c] = r[i]; c++ }
        } else {
            val idx = (0 until n).sortedByDescending { m[it] }.take(47)
            for (i in idx) { px[c] = x[i]; py[c] = y[i]; pvx[c] = vx[i]; pvy[c] = vy[i]; pm[c] = m[i]; pr[c] = r[i]; c++ }
        }
        var qx = gx; var qy = gy; var qvx = gvx; var qvy = gvy
        var outN = 0
        for (s in 0 until steps) {
            // corps réels (Euler semi-implicite, suffisant pour un aperçu)
            for (i in 0 until c) {
                var aix = 0f; var aiy = 0f
                for (j in 0 until c) {
                    if (j == i) continue
                    val ddx = px[j] - px[i]; val ddy = py[j] - py[i]
                    val d2 = ddx * ddx + ddy * ddy + EPS2
                    val f = G * pm[j] / (d2 * sqrt(d2))
                    aix += f * ddx; aiy += f * ddy
                }
                pvx[i] += aix * dt; pvy[i] += aiy * dt
            }
            for (i in 0 until c) { px[i] += pvx[i] * dt; py[i] += pvy[i] * dt }
            var gax = 0f; var gay = 0f
            var hit = false
            for (j in 0 until c) {
                val ddx = px[j] - qx; val ddy = py[j] - qy
                val dd = ddx * ddx + ddy * ddy
                val rr = (pr[j] + gr) * 0.85f
                if (dd < rr * rr) hit = true
                val d2 = dd + EPS2
                val f = G * pm[j] / (d2 * sqrt(d2))
                gax += f * ddx; gay += f * ddy
            }
            qvx += gax * dt; qvy += gay * dt
            qx += qvx * dt; qy += qvy * dt
            if (s % every == 0 || hit) {
                if (outN * 2 + 1 >= out.size) break
                out[outN * 2] = qx; out[outN * 2 + 1] = qy; outN++
            }
            if (hit) break
        }
        return outN
    }
}
