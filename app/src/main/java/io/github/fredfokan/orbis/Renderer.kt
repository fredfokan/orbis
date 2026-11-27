package io.github.fredfokan.orbis

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Dessine la simulation sur un Canvas Android. Indépendant de la vue : sert aussi à
 * l'économiseur d'écran. Toutes les coordonnées sont converties à la main en pixels écran.
 */
class Renderer(private val density: Float) {
    var w = 1; private set
    var h = 1; private set

    // caméra : centre du monde (cx, cy), zoom = pixels écran par unité du monde
    var cx = 0f
    var cy = 0f
    var zoom = 1f
    var tiltX = 0f
    var tiltY = 0f

    var showTrails = true
    var showGrid = true

    fun sx(wx: Float) = (wx - cx) * zoom + w * 0.5f
    fun sy(wy: Float) = (wy - cy) * zoom + h * 0.5f
    fun wx(px: Float) = (px - w * 0.5f) / zoom + cx
    fun wy(py: Float) = (py - h * 0.5f) / zoom + cy

    companion object {
        val DUST_PALETTE = intArrayOf(
            0xCFEFFF, 0x5AA0FF, 0xFF5ACD, 0xFFE2B0, 0xFF7A30, 0xFFD040, 0xA89880, 0xFFFFFF,
        )
        const val NEON_CYAN = 0x00F0FF
        const val NEON_MAGENTA = 0xFF2BD6
    }

    // ---- sprites ----
    private val glow: Bitmap = makeGlow(256)
    private val sphere: Bitmap = makeSphere(256)
    private val glowSrc = Rect(0, 0, glow.width, glow.height)
    private val sphereSrc = Rect(0, 0, sphere.width, sphere.height)
    private val dst = RectF()

    private val addPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS }
    private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val addStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; blendMode = BlendMode.PLUS }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND; blendMode = BlendMode.PLUS
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; blendMode = BlendMode.PLUS }
    private val filterCache = HashMap<Long, PorterDuffColorFilter>()

    private fun tint(color: Int, mode: PorterDuff.Mode): PorterDuffColorFilter {
        val key = (color.toLong() and 0xFFFFFFFFL) or (mode.ordinal.toLong() shl 32)
        return filterCache.getOrPut(key) { PorterDuffColorFilter(color or (0xFF shl 24), mode) }
    }

    // ---- fond ----
    private var nebula: Bitmap? = null
    private val nebulaPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val vignette = Paint()
    private val scan = Paint()
    private val starU = FloatArray(3 * 260)
    private val starV = FloatArray(3 * 260)
    private val starPts = Array(3) { FloatArray(260 * 2) }
    private val starPaint = Array(3) { i ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = density * (0.9f + i * 0.55f)
            color = Color.argb(90 + i * 60, 210, 225, 255)
        }
    }

    // ---- tampons de dessin ----
    private val dustBuf = Array(Sim.DUST_COLORS * 2) { FloatArray(Sim.DUST_CAP * 2) }
    private val dustCount = IntArray(Sim.DUST_COLORS * 2)
    private val dustPaints = Array(Sim.DUST_COLORS * 2) { i ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND; blendMode = BlendMode.PLUS
            val c = DUST_PALETTE[i % Sim.DUST_COLORS]
            color = c or ((if (i < Sim.DUST_COLORS) 200 else 80) shl 24)
        }
    }
    private val trailBuf = Array(4) { FloatArray(Sim.TRAIL * 4 + 8) }
    private val trailCount = IntArray(4)
    private var gridBuf = FloatArray(0)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = density * 0.8f; blendMode = BlendMode.PLUS
        color = Color.argb(34, 0, 240, 255)
    }
    private val gridMajorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = density * 1.1f; blendMode = BlendMode.PLUS
        color = Color.argb(60, 255, 43, 214)
    }

    init {
        val rnd = Random(7)
        for (i in starU.indices) { starU[i] = rnd.nextFloat(); starV[i] = rnd.nextFloat() }
    }

    fun resize(width: Int, height: Int) {
        if (width == w && height == h) return
        w = max(1, width); h = max(1, height)
        nebula = makeNebula(max(64, w / 4), max(64, h / 4))
        val r = sqrt((w * w + h * h).toFloat()) * 0.62f
        vignette.shader = RadialGradient(
            w / 2f, h / 2f, r, intArrayOf(0x00000000, 0x00000000, 0xC0000000.toInt()),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP,
        )
        val sl = Bitmap.createBitmap(1, 4, Bitmap.Config.ARGB_8888)
        sl.setPixel(0, 0, Color.argb(26, 0, 0, 0)); sl.setPixel(0, 1, Color.argb(26, 0, 0, 0))
        scan.shader = BitmapShader(sl, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun draw(c: Canvas, s: Sim, t: Float) {
        drawBackground(c)
        if (showGrid) drawGrid(c, s)
        if (showTrails) drawTrails(c, s)
        drawDust(c, s)
        drawBodies(c, s, t)
        drawFlashes(c, s)
    }

    fun drawPost(c: Canvas) {
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignette)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), scan)
    }

    private fun drawBackground(c: Canvas) {
        c.drawColor(0xFF05040C.toInt())
        val nb = nebula
        if (nb != null) {
            // nébuleuse : parallaxe très lente
            val ox = (-cx * zoom * 0.015f + tiltX * density * 10f) % (w * 0.15f)
            val oy = (-cy * zoom * 0.015f + tiltY * density * 10f) % (h * 0.15f)
            dst.set(-w * 0.2f + ox, -h * 0.2f + oy, w * 1.2f + ox, h * 1.2f + oy)
            c.drawBitmap(nb, null, dst, nebulaPaint)
        }
        val lz = ln(zoom.coerceAtLeast(0.01f))
        for (layer in 0 until 3) {
            val f = 0.02f + layer * 0.035f
            val tile = max(w, h) * (1.1f + layer * 0.25f)
            val ox = -cx * zoom * f + tiltX * density * (6f + layer * 9f) + lz * 40f * layer
            val oy = -cy * zoom * f + tiltY * density * (6f + layer * 9f) + lz * 25f * layer
            val pts = starPts[layer]
            var k = 0
            for (i in 0 until 260) {
                var px = (starU[layer * 260 + i] * tile + ox) % tile
                var py = (starV[layer * 260 + i] * tile + oy) % tile
                if (px < 0) px += tile
                if (py < 0) py += tile
                if (px < w && py < h) { pts[k++] = px; pts[k++] = py }
            }
            c.drawPoints(pts, 0, k, starPaint[layer])
        }
    }

    /** Grille d'espace-temps : chaque nœud est attiré vers les masses (façon « toile » de la relativité). */
    private val heavy = IntArray(24)
    private fun drawGrid(c: Canvas, s: Sim) {
        // pas de grille en unités du monde : puissance de 2 donnant ~56 dp à l'écran
        val target = 34f * density / zoom
        val step = 2f.pow(ceil(ln(target) / ln(2f)))
        val pad = 3
        val x0 = floor(wx(0f) / step).toInt() - pad
        val x1 = ceil(wx(w.toFloat()) / step).toInt() + pad
        val y0 = floor(wy(0f) / step).toInt() - pad
        val y1 = ceil(wy(h.toFloat()) / step).toInt() + pad
        val nx = x1 - x0 + 1; val ny = y1 - y0 + 1
        if (nx * ny > 12000) return
        // corps les plus lourds
        var hn = 0
        for (i in 0 until s.n) {
            if (s.m[i] < 100f) continue
            if (hn < heavy.size) heavy[hn++] = i
            else {
                var mi = 0
                for (q in 1 until hn) if (s.m[heavy[q]] < s.m[heavy[mi]]) mi = q
                if (s.m[i] > s.m[heavy[mi]]) heavy[mi] = i
            }
        }
        val gx = FloatArray(nx * ny); val gy = FloatArray(nx * ny)
        for (j in 0 until ny) for (i in 0 until nx) {
            val px = (x0 + i) * step; val py = (y0 + j) * step
            var ddx = 0f; var ddy = 0f
            for (q in 0 until hn) {
                val b = heavy[q]
                val vx = s.x[b] - px; val vy = s.y[b] - py
                val d = sqrt(vx * vx + vy * vy) + 1f
                val k = 1.2f * s.m[b] / d
                val pull = d * k / (k + d) // sature : jamais plus loin que le corps
                ddx += vx / d * pull; ddy += vy / d * pull
            }
            gx[j * nx + i] = sx(px + ddx); gy[j * nx + i] = sy(py + ddy)
        }
        val need = (nx * ny * 2) * 4
        if (gridBuf.size < need) gridBuf = FloatArray(need)
        var k = 0
        for (j in 0 until ny) for (i in 0 until nx - 1) {
            val a = j * nx + i
            gridBuf[k++] = gx[a]; gridBuf[k++] = gy[a]; gridBuf[k++] = gx[a + 1]; gridBuf[k++] = gy[a + 1]
        }
        for (j in 0 until ny - 1) for (i in 0 until nx) {
            val a = j * nx + i
            gridBuf[k++] = gx[a]; gridBuf[k++] = gy[a]; gridBuf[k++] = gx[a + nx]; gridBuf[k++] = gy[a + nx]
        }
        c.drawLines(gridBuf, 0, k, gridPaint)
        // axes majeurs (tous les 8 pas) en magenta
        k = 0
        for (j in 0 until ny) {
            if ((y0 + j) % 8 != 0) continue
            for (i in 0 until nx - 1) {
                val a = j * nx + i
                gridBuf[k++] = gx[a]; gridBuf[k++] = gy[a]; gridBuf[k++] = gx[a + 1]; gridBuf[k++] = gy[a + 1]
            }
        }
        for (i in 0 until nx) {
            if ((x0 + i) % 8 != 0) continue
            for (j in 0 until ny - 1) {
                val a = j * nx + i
                gridBuf[k++] = gx[a]; gridBuf[k++] = gy[a]; gridBuf[k++] = gx[a + nx]; gridBuf[k++] = gy[a + nx]
            }
        }
        if (k > 0) c.drawLines(gridBuf, 0, k, gridMajorPaint)
    }

    private fun drawTrails(c: Canvas, s: Sim) {
        val T = Sim.TRAIL
        for (i in 0 until s.n) {
            val len = s.tLen[i]
            if (len < 2) continue
            java.util.Arrays.fill(trailCount, 0)
            val head = s.tHead[i]
            var prevX = sx(s.x[i]); var prevY = sy(s.y[i])
            // du plus récent au plus ancien
            for (q in 0 until len) {
                val idx = (head - 1 - q + T) % T
                val px = sx(s.tx[i * T + idx]); val py = sy(s.ty[i * T + idx])
                val bucket = min(3, q * 4 / len)
                val buf = trailBuf[bucket]
                var n = trailCount[bucket]
                buf[n++] = prevX; buf[n++] = prevY; buf[n++] = px; buf[n++] = py
                trailCount[bucket] = n
                prevX = px; prevY = py
            }
            val col = s.color[i]
            val k = s.kind[i]
            val width = density * when (k) { Kind.STAR -> 2.2f; Kind.HOLE -> 2f; Kind.GIANT -> 1.8f; Kind.ROCK -> 0.8f; else -> 1.3f }
            linePaint.strokeWidth = width
            val baseA = if (k == Kind.ROCK) 90 else 190
            for (b in 0 until 4) {
                if (trailCount[b] == 0) continue
                linePaint.color = col or ((baseA * (4 - b) / 4) shl 24)
                c.drawLines(trailBuf[b], 0, trailCount[b], linePaint)
            }
        }
    }

    private fun drawDust(c: Canvas, s: Sim) {
        java.util.Arrays.fill(dustCount, 0)
        val margin = 10f
        val wf = w + margin; val hf = h + margin
        for (k in 0 until s.dn) {
            val px = sx(s.dx[k]); val py = sy(s.dy[k])
            if (px < -margin || py < -margin || px > wf || py > hf) continue
            val life = s.dlife[k]
            val b = if (life in 0f..0.8f) s.dc[k] + Sim.DUST_COLORS else s.dc[k]
            val n = dustCount[b]
            dustBuf[b][n] = px; dustBuf[b][n + 1] = py
            dustCount[b] = n + 2
        }
        val size = density * (1.5f + 0.9f * min(1f, zoom))
        for (b in dustBuf.indices) {
            if (dustCount[b] == 0) continue
            val p = dustPaints[b]
            // halo : même point, plus gros et très transparent (additif → les amas brillent)
            val a = p.alpha
            p.strokeWidth = size * 3.2f; p.alpha = if (b < Sim.DUST_COLORS) 34 else 16
            c.drawPoints(dustBuf[b], 0, dustCount[b], p)
            p.strokeWidth = size; p.alpha = a
            c.drawPoints(dustBuf[b], 0, dustCount[b], p)
        }
    }

    private fun sprite(c: Canvas, bmp: Bitmap, src: Rect, x: Float, y: Float, rad: Float, color: Int, alpha: Int, mode: PorterDuff.Mode, paint: Paint) {
        dst.set(x - rad, y - rad, x + rad, y + rad)
        paint.colorFilter = tint(color, mode)
        paint.alpha = alpha.coerceIn(0, 255)
        c.drawBitmap(bmp, src, dst, paint)
    }

    private fun drawBodies(c: Canvas, s: Sim, t: Float) {
        // étoiles d'abord (halo), puis planètes, puis trous noirs par-dessus
        for (i in 0 until s.n) {
            if (s.kind[i] != Kind.STAR) continue
            val x = sx(s.x[i]); val y = sy(s.y[i])
            val R = max(s.r[i] * zoom, 4f * density)
            if (x < -R * 8 || y < -R * 8 || x > w + R * 8 || y > h + R * 8) continue
            val col = s.color[i]
            val pulse = 1f + 0.05f * sin(t * 2.7f + s.id[i])
            sprite(c, glow, glowSrc, x, y, R * 7f * pulse, col, 90, PorterDuff.Mode.SRC_IN, addPaint)
            sprite(c, glow, glowSrc, x, y, R * 2.6f, col, 230, PorterDuff.Mode.SRC_IN, addPaint)
            fill.color = Sim.lerpColor(col, 0xFFFFFF, 0.75f) or (0xFF shl 24)
            c.drawCircle(x, y, R, fill)
            sprite(c, glow, glowSrc, x, y, R * 1.4f, 0xFFFFFF, 200, PorterDuff.Mode.SRC_IN, addPaint)
            // aigrettes de diffraction
            val sp = R * 5.5f * pulse
            linePaint.strokeWidth = density * 1.2f
            linePaint.color = col or (70 shl 24)
            c.drawLine(x - sp, y, x + sp, y, linePaint)
            c.drawLine(x, y - sp, x, y + sp, linePaint)
        }
        for (i in 0 until s.n) {
            val k = s.kind[i]
            if (k == Kind.STAR || k == Kind.HOLE) continue
            val x = sx(s.x[i]); val y = sy(s.y[i])
            val R = max(s.r[i] * zoom, (if (k == Kind.ROCK) 1.6f else 2.6f) * density)
            if (x < -R * 3 || y < -R * 3 || x > w + R * 3 || y > h + R * 3) continue
            val col = s.color[i]
            // direction de la lumière : étoile qui éclaire le plus
            var best = -1; var bestF = 0f
            for (j in 0 until s.n) {
                if (s.kind[j] != Kind.STAR) continue
                val dx = s.x[j] - s.x[i]; val dy = s.y[j] - s.y[i]
                val f = s.m[j] / (dx * dx + dy * dy + 1f)
                if (f > bestF) { bestF = f; best = j }
            }
            val ang = if (best >= 0) atan2(s.y[best] - s.y[i], s.x[best] - s.x[i]) * 57.29578f else -135f
            if (k != Kind.ROCK) sprite(c, glow, glowSrc, x, y, R * 1.9f, col, 70, PorterDuff.Mode.SRC_IN, addPaint)
            c.save()
            c.rotate(ang, x, y)
            sprite(c, sphere, sphereSrc, x, y, R, col, 255, PorterDuff.Mode.MULTIPLY, spritePaint)
            c.restore()
            if (s.ringed[i]) {
                c.save()
                c.rotate(-25f + (s.id[i] % 7) * 9f, x, y)
                addStroke.strokeWidth = R * 0.28f
                addStroke.color = Sim.lerpColor(col, 0xFFFFFF, 0.4f) or (120 shl 24)
                dst.set(x - R * 2.3f, y - R * 0.62f, x + R * 2.3f, y + R * 0.62f)
                c.drawOval(dst, addStroke)
                c.restore()
            }
        }
        for (i in 0 until s.n) {
            if (s.kind[i] != Kind.HOLE) continue
            val x = sx(s.x[i]); val y = sy(s.y[i])
            val R = max(s.r[i] * zoom, 4f * density)
            if (x < -R * 6 || y < -R * 6 || x > w + R * 6 || y > h + R * 6) continue
            sprite(c, glow, glowSrc, x, y, R * 5.5f, 0xFF7A30, 120, PorterDuff.Mode.SRC_IN, addPaint)
            sprite(c, glow, glowSrc, x, y, R * 2.3f, 0xFFC070, 210, PorterDuff.Mode.SRC_IN, addPaint)
            // disque d'accrétion incliné, qui tourne
            c.save()
            c.rotate(-18f, x, y)
            addStroke.strokeWidth = R * 0.35f
            addStroke.color = 0xFFD8A0 or (170 shl 24)
            dst.set(x - R * 2.2f, y - R * 0.55f, x + R * 2.2f, y + R * 0.55f)
            c.drawOval(dst, addStroke)
            c.restore()
            fill.color = Color.BLACK
            c.drawCircle(x, y, R, fill)
            // anneau de photons
            stroke.strokeWidth = max(1.2f * density, R * 0.12f)
            stroke.color = Color.argb(230, 255, 236, 200)
            c.drawCircle(x, y, R * 1.08f, stroke)
            stroke.strokeWidth = density
            stroke.color = Color.argb(60 + (40 * sin(t * 3f + s.id[i])).toInt().coerceAtLeast(0), 180, 220, 255)
            c.drawCircle(x, y, R * 1.7f, stroke)
        }
    }

    private fun drawFlashes(c: Canvas, s: Sim) {
        for (f in s.flashes) {
            val u = f.age / f.life
            val e = 1f - (1f - u) * (1f - u)
            val x = sx(f.x); val y = sy(f.y)
            val R = max(f.size * zoom * (0.35f + 0.65f * e), 6f * density)
            val a = ((1f - u) * (1f - u) * 255).toInt()
            sprite(c, glow, glowSrc, x, y, R * 2.2f, f.color, a, PorterDuff.Mode.SRC_IN, addPaint)
            if (f.ring) {
                addStroke.strokeWidth = density * 3f * (1f - u) + 0.5f
                addStroke.color = f.color or ((a * 0.8f).toInt() shl 24)
                c.drawCircle(x, y, R * 1.3f, addStroke)
            }
        }
    }

    // ---- génération des images ----
    private fun makeGlow(size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        p.shader = RadialGradient(
            r, r, r,
            intArrayOf(0xFFFFFFFF.toInt(), 0x99FFFFFF.toInt(), 0x30FFFFFF, 0x0CFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.12f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(r, r, r, p)
        return b
    }

    private fun makeSphere(size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        // éclairée depuis +x (on tourne le sprite vers l'étoile)
        p.shader = RadialGradient(
            r * 1.55f, r * 0.92f, r * 1.75f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFD0D0D0.toInt(), 0xFF6A6A6A.toInt(), 0xFF1A1A1E.toInt(), 0xFF0C0C10.toInt()),
            floatArrayOf(0f, 0.25f, 0.55f, 0.8f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(r, r, r - 1, p)
        // liseré d'atmosphère côté jour
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = size * 0.035f
            shader = RadialGradient(r * 1.9f, r, r * 1.3f, 0x90FFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        c.drawCircle(r, r, r - size * 0.03f, rim)
        return b
    }

    private fun makeNebula(bw: Int, bh: Int): Bitmap {
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val rnd = Random(1234)
        val cols = intArrayOf(0x3A1070, 0x0C4A5A, 0x5A1048, 0x10205A, 0x2A0A50)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 9) {
            val x = rnd.nextFloat() * bw; val y = rnd.nextFloat() * bh
            val r = (0.25f + rnd.nextFloat() * 0.5f) * max(bw, bh)
            val col = cols[i % cols.size]
            p.shader = RadialGradient(x, y, r, (col or (0x55 shl 24)), col, Shader.TileMode.CLAMP)
            p.shader = RadialGradient(x, y, r, intArrayOf(col or (0x50 shl 24), col or (0x18 shl 24), col), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
        }
        return b
    }
}
