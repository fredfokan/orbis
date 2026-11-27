package io.github.fredfokan.orbis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class Preset(val key: String, val title: String, val blurb: String, val viewRadius: Float, val build: (Sim) -> Unit)

object Presets {
    private val rnd = Random(42)
    private const val TAU = (2 * PI).toFloat()

    val all = listOf(
        Preset("collision", "COLLISION GALACTIQUE",
            "Deux galaxies se frôlent : les forces de marée arrachent de longues queues d'étoiles.", 1150f) { s ->
            galaxy(s, -700f, -300f, 150f, 0f, 15000f, 2600, 430f, false, intArrayOf(0, 1, 3))
            galaxy(s, 700f, 300f, -150f, 0f, 15000f, 2600, 430f, false, intArrayOf(2, 3, 7))
        },
        Preset("galaxie", "GALAXIE SPIRALE",
            "5 000 étoiles autour d'un trou noir : la rotation différentielle enroule les bras en anneaux. Lance une étoile au travers.", 900f) { s ->
            galaxy(s, 0f, 0f, 0f, 0f, 20000f, 5200, 650f, false, intArrayOf(0, 1, 3, 7))
        },
        Preset("solaire", "SYSTÈME SOLAIRE",
            "Une étoile, sept planètes et une ceinture d'astéroïdes, sur des orbites stables.", 1250f) { s ->
            val sun = s.add(0f, 0f, 0f, 0f, 6000f, col = 0xFFD45A)
            val v = FloatArray(2)
            // masses faibles (orbites stables) mais tailles « lisibles » à l'écran
            fun planet(d: Float, a: Float, mass: Float, kind: Int, radius: Float, col: Int, rings: Boolean = false) {
                val px = cos(a) * d; val py = sin(a) * d
                s.orbitVelocity(sun, px, py, v)
                val i = s.add(px, py, v[0], v[1], mass, kind, col)
                s.r[i] = radius; s.ringed[i] = rings
            }
            planet(150f, 0.3f, 0.6f, Kind.PLANET, 5f, 0xC8643C)
            planet(230f, 2.2f, 1.6f, Kind.PLANET, 7f, 0xD9B46A)
            planet(330f, 4.1f, 2f, Kind.PLANET, 8f, 0x3EC9C1)
            planet(440f, 5.6f, 1f, Kind.PLANET, 6f, 0xE07BB0)
            for (k in 0 until 1000) {
                val d = 560f + rnd.nextFloat() * 60f
                val a = rnd.nextFloat() * TAU
                val px = cos(a) * d; val py = sin(a) * d
                s.orbitVelocity(sun, px, py, v)
                s.addDust(px, py, v[0], v[1], 6)
            }
            planet(850f, 1.1f, 25f, Kind.GIANT, 24f, 0xD9A86A, rings = false)
            planet(1300f, 3.3f, 15f, Kind.GIANT, 20f, 0xE8C9A0, rings = true)
            planet(1650f, 0.2f, 3f, Kind.PLANET, 10f, 0x7FA4E8)
        },
        Preset("binaire", "ÉTOILE BINAIRE",
            "Deux soleils en valse, des planètes circumbinaires et un anneau de poussière.", 1350f) { s ->
            val m = 6000f; val d = 300f
            val vv = sqrt(Sim.G * m / (2 * d))
            s.add(-d / 2, 0f, 0f, -vv, m, col = 0xFFB04A)
            s.add(d / 2, 0f, 0f, vv, m, col = 0x9CC4FF)
            val M = 2 * m
            fun orb(r: Float, a: Float, mass: Float) {
                val v = sqrt(Sim.G * M / r)
                s.add(cos(a) * r, sin(a) * r, -sin(a) * v, cos(a) * v, mass)
            }
            orb(760f, 0.5f, 14f); orb(980f, 2.8f, 600f); orb(1180f, 4.6f, 18f)
            for (k in 0 until 1800) {
                val r = 1300f + rnd.nextFloat() * 90f
                val a = rnd.nextFloat() * TAU
                val v = sqrt(Sim.G * M / r)
                s.addDust(cos(a) * r, sin(a) * r, -sin(a) * v, cos(a) * v, if (k % 2 == 0) 0 else 2)
            }
        },
        Preset("huit", "BALLET À TROIS",
            "La chorégraphie en « 8 » de Chenciner et Montgomery : trois étoiles sur une seule orbite.", 420f) { s ->
            val L = 260f; val m = 6000f
            val vs = sqrt(Sim.G * m / L)
            val x1 = 0.97000436f; val y1 = -0.24308753f
            val v3x = -0.93240737f; val v3y = -0.86473146f
            s.add(x1 * L, y1 * L, -v3x / 2 * vs, -v3y / 2 * vs, m, col = 0xFF5ACD)
            s.add(-x1 * L, -y1 * L, -v3x / 2 * vs, -v3y / 2 * vs, m, col = 0x5AE6FF)
            s.add(0f, 0f, v3x * vs, v3y * vs, m, col = 0xFFD45A)
        },
        Preset("accretion", "ACCRÉTION",
            "Un disque de 240 planétésimaux autour d'une jeune étoile : regarde les planètes naître.", 900f) { s ->
            val sun = s.add(0f, 0f, 0f, 0f, 6000f, col = 0xFFC45A)
            val v = FloatArray(2)
            for (k in 0 until 240) {
                val d = 130f + rnd.nextFloat() * 720f
                val a = rnd.nextFloat() * TAU
                val px = cos(a) * d; val py = sin(a) * d
                s.orbitVelocity(sun, px, py, v)
                val e = 0.94f + rnd.nextFloat() * 0.12f
                s.add(px, py, v[0] * e, v[1] * e, 0.5f + rnd.nextFloat() * rnd.nextFloat() * 14f)
            }
            for (k in 0 until 1200) {
                val d = 160f + rnd.nextFloat() * 700f
                val a = rnd.nextFloat() * TAU
                val px = cos(a) * d; val py = sin(a) * d
                s.orbitVelocity(sun, px, py, v)
                s.addDust(px, py, v[0], v[1], if (k % 3 == 0) 3 else 6)
            }
        },
        Preset("effondrement", "EFFONDREMENT",
            "Sept géantes bleues en amas : elles fusionnent jusqu'à la masse critique… puis supernova.", 1300f) { s ->
            val v = FloatArray(2)
            for (k in 0 until 7) {
                val a = k * TAU / 7 + rnd.nextFloat() * 0.4f
                val d = 650f + rnd.nextFloat() * 550f
                val m = 16000f + rnd.nextFloat() * 9000f
                // vitesse de rotation volontairement trop faible : l'amas s'effondre lentement
                val vv = sqrt(Sim.G * 140000f / d) * 0.45f
                s.add(cos(a) * d, sin(a) * d, -sin(a) * vv, cos(a) * vv, m)
            }
            for (k in 0 until 1500) {
                val a = rnd.nextFloat() * TAU
                val d = 200f + rnd.nextFloat() * 1100f
                val vv = sqrt(Sim.G * 140000f / d) * 0.45f
                s.addDust(cos(a) * d, sin(a) * d, -sin(a) * vv, cos(a) * vv, if (k % 2 == 0) 1 else 0)
            }
        },
        Preset("vide", "VIDE", "Une toile blanche… enfin, noire. À toi de créer l'univers.", 700f) { _ -> },
    )

    fun byKey(k: String) = all.firstOrNull { it.key == k } ?: all[0]

    /** Galaxie : trou noir central + bulbe + deux bras spiraux de poussières en orbite circulaire. */
    fun galaxy(
        s: Sim, cx: Float, cy: Float, gvx: Float, gvy: Float, holeMass: Float,
        count: Int, radius: Float, clockwise: Boolean, colors: IntArray,
    ) {
        s.add(cx, cy, gvx, gvy, holeMass, Kind.HOLE)
        val dir = if (clockwise) -1f else 1f
        val rmin = 45f
        for (k in 0 until count) {
            val bulge = k % 5 == 0
            val r: Float
            var a: Float
            if (bulge) {
                r = rmin + (-ln(1f - rnd.nextFloat() * 0.95f)) * radius * 0.12f
                a = rnd.nextFloat() * TAU
            } else {
                r = rmin + rnd.nextFloat() * rnd.nextFloat().let { 0.4f + 0.6f * it } * (radius - rmin)
                val arm = (k % 2) * PI.toFloat()
                // spirale logarithmique + dispersion qui diminue avec la distance
                a = arm - dir * 2.4f * ln(r / rmin) + (rnd.nextFloat() - 0.5f) * (0.35f + 1.2f * exp(-r / radius * 3f))
            }
            val px = cx + cos(a) * r; val py = cy + sin(a) * r
            val v = sqrt(Sim.G * holeMass / r)
            val c = if (bulge) 3 else colors[rnd.nextInt(colors.size)]
            s.addDust(px, py, gvx - sin(a) * v * dir, gvy + cos(a) * v * dir, c)
        }
    }
}
