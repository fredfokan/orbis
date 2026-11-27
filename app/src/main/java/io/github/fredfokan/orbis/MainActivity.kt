package io.github.fredfokan.orbis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.util.Locale

val Cyan = Color(0xFF00F0FF)
val Magenta = Color(0xFFFF2BD6)
val Yellow = Color(0xFFF5E400)
val Panel = Color(0xCC07060F)
val Dim = Color(0xFF7F8AA8)

fun mono(size: TextUnit, color: Color = Cyan, glow: Boolean = false, weight: FontWeight = FontWeight.Bold) = TextStyle(
    fontFamily = FontFamily.Monospace, fontSize = size, color = color, fontWeight = weight,
    shadow = if (glow) Shadow(color.copy(alpha = 0.9f), Offset.Zero, 18f) else null,
)

class MainActivity : ComponentActivity() {
    private lateinit var orbis: OrbisView

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // options de lancement (tests) : --ez muet true, --ez demo true, --es preset <clé>
        val demo = intent.getBooleanExtra("demo", false)
        orbis = OrbisView(this, demo)
        orbis.sound = sound
        sound.enabled = getPreferences(MODE_PRIVATE).getBoolean("son", true) && !intent.getBooleanExtra("muet", false)
        if (demo) { orbis.startDemo(); setContentView(orbis); return }
        orbis.loadPreset(intent.getStringExtra("preset") ?: "collision")
        setContent { OrbisScreen(orbis) }
    }

    private val sound = SoundEngine()
    override fun onPause() { super.onPause(); orbis.paused = true; sound.stop() }
    override fun onResume() { super.onResume(); orbis.paused = pausedByUser; sound.start() }

    companion object { var pausedByUser = false }
}

@Composable
fun OrbisScreen(view: OrbisView) {
    var stats by remember { mutableStateOf<Stats?>(null) }
    var paused by remember { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(1) }
    var trails by remember { mutableStateOf(true) }
    var grid by remember { mutableStateOf(true) }
    var tool by remember { mutableStateOf(Tool.PLANET) }
    var scenarios by remember { mutableStateOf(false) }
    var cinema by remember { mutableStateOf(false) }
    var soundOn by remember { mutableStateOf(view.sound?.enabled ?: true) }
    var intro by remember { mutableStateOf(true) }
    var banner by remember { mutableStateOf<String?>(null) }
    var lastNovas by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(Presets.byKey(view.presetKey).title) }

    LaunchedEffect(Unit) {
        view.onStats = { s ->
            if (s.novas > lastNovas) { banner = "⚠ SUPERNOVA — UN TROU NOIR EST NÉ" }
            lastNovas = s.novas
            stats = s
        }
        delay(3200); intro = false
    }
    LaunchedEffect(banner) { if (banner != null) { delay(3500); banner = null } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())

        AnimatedVisibility(!cinema, enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                // ---- en-tête ----
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        androidx.compose.material3.Text("ORBIS", style = mono(26.sp, Cyan, glow = true, weight = FontWeight.Black))
                        androidx.compose.material3.Text("// $title", style = mono(10.sp, Magenta))
                    }
                    stats?.let { s ->
                        Column(horizontalAlignment = Alignment.End) {
                            StatLine("CORPS", s.bodies.toString())
                            StatLine("POUSSIÈRES", s.dust.toString())
                            StatLine("FUSIONS", s.merges.toString())
                            StatLine("T+", String.format(Locale.FRANCE, "%.1fs", s.simTime))
                            StatLine("FPS", s.fps.toString(), if (s.fps < 40) Yellow else Cyan)
                        }
                    }
                }
                // ---- commandes ----
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Chip(if (paused) "▶ LECTURE" else "❚❚ PAUSE", paused, Yellow) {
                        paused = !paused; view.paused = paused; MainActivity.pausedByUser = paused
                    }
                    listOf(0 to "×¼", 1 to "×1", 2 to "×3").forEach { (k, l) ->
                        Chip(l, speed == k) { speed = k; view.timeScale = floatArrayOf(0.25f, 1f, 3f)[k] }
                    }
                    Chip("TRAÎNÉES", trails) { trails = !trails; view.rd.showTrails = trails }
                    Chip("GRILLE", grid) { grid = !grid; view.rd.showGrid = grid }
                    Chip("◎ CAM AUTO", stats?.autoCam ?: true) { if (stats?.autoCam == true) view.follow = false else view.fitView() }
                    Chip("✕ VIDER", false, Magenta) { view.clearAll(); title = Presets.byKey("vide").title }
                    Chip(if (soundOn) "♪ SON" else "♪ MUET", soundOn) {
                        soundOn = !soundOn; view.sound?.enabled = soundOn
                        (view.context as? ComponentActivity)?.getPreferences(android.content.Context.MODE_PRIVATE)?.edit()?.putBoolean("son", soundOn)?.apply()
                    }
                    Chip("◉ CAPTURE", false) {
                        banner = if (view.capture()) "✓ CAPTURE ENREGISTRÉE DANS IMAGES/ORBIS" else "✕ CAPTURE IMPOSSIBLE"
                    }
                    Chip("◱ CINÉMA", false) { cinema = true }
                }
                Spacer(Modifier.weight(1f))

                banner?.let {
                    androidx.compose.material3.Text(
                        it, style = mono(14.sp, Yellow, glow = true),
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(8.dp),
                    )
                }

                // ---- fiche de l'astre sélectionné ----
                stats?.takeIf { it.selKind != null }?.let { s ->
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            .border(1.dp, Cyan.copy(alpha = 0.7f), CutCornerShape(topEnd = 12.dp))
                            .background(Panel, CutCornerShape(topEnd = 12.dp)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            androidx.compose.material3.Text("SCAN #${s.selId} · ${s.selKind}", style = mono(12.sp, Cyan, glow = true))
                            androidx.compose.material3.Text(
                                "MASSE ${fmt(s.selMass)}  VITESSE ${s.selSpeed.toInt()}  RAYON ${s.selRadius.toInt()}",
                                style = mono(10.sp, Dim, weight = FontWeight.Normal),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Chip("✕", false, Magenta) { view.select(-1) }
                    }
                }

                // ---- scénarios + outils ----
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Chip("☰ SCÉNARIOS", scenarios, Magenta) { scenarios = !scenarios }
                }
                androidx.compose.material3.Text(
                    "TAPE : mise en orbite · GLISSE : lancer · 2 DOIGTS : zoom/déplacer · TAPE UN ASTRE : le suivre",
                    style = mono(9.sp, Dim, weight = FontWeight.Normal),
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Tool.entries.forEach { t ->
                        ToolButton(t, tool == t) { tool = t; view.tool = t }
                    }
                }
            }
        }

        // ---- panneau des scénarios ----
        AnimatedVisibility(
            scenarios && !cinema,
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(10.dp)
                    .border(1.dp, Magenta.copy(alpha = 0.8f), CutCornerShape(topStart = 18.dp))
                    .background(Color(0xF007060F), CutCornerShape(topStart = 18.dp))
                    .verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Text("SCÉNARIOS", style = mono(16.sp, Magenta, glow = true), modifier = Modifier.weight(1f))
                    Chip("✕", false, Magenta) { scenarios = false }
                }
                Presets.all.forEach { p ->
                    Column(
                        Modifier.fillMaxWidth()
                            .border(1.dp, Cyan.copy(alpha = if (p.key == view.presetKey) 0.9f else 0.25f), CutCornerShape(topEnd = 10.dp))
                            .clickable {
                                view.loadPreset(p.key); title = p.title; scenarios = false
                                lastNovas = 0
                            }
                            .padding(10.dp),
                    ) {
                        androidx.compose.material3.Text("▸ ${p.title}", style = mono(13.sp, Cyan))
                        androidx.compose.material3.Text(p.blurb, style = mono(10.sp, Dim, weight = FontWeight.Normal))
                    }
                }
            }
        }

        // ---- mode cinéma : bouton discret pour revenir ----
        if (cinema) {
            Box(
                Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp)
                    .size(44.dp).alpha(0.35f).border(1.dp, Cyan, CutCornerShape(8.dp))
                    .clickable { cinema = false },
                contentAlignment = Alignment.Center,
            ) { androidx.compose.material3.Text("◲", style = mono(18.sp)) }
        }

        // ---- intro ----
        AnimatedVisibility(intro, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable(remember { MutableInteractionSource() }, null) { intro = false },
            ) {
                androidx.compose.material3.Text("ORBIS", style = mono(64.sp, Cyan, glow = true, weight = FontWeight.Black))
                Box(Modifier.width(220.dp).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Magenta, Color.Transparent))))
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.Text("SIMULATEUR GRAVITATIONNEL À N CORPS", style = mono(11.sp, Magenta))
                androidx.compose.material3.Text("crée · lance · fusionne · effondre", style = mono(10.sp, Dim, weight = FontWeight.Normal))
            }
        }
    }
}

fun fmt(v: Float): String = when {
    v >= 10000f -> String.format(Locale.FRANCE, "%.1fk", v / 1000f)
    v >= 100f -> v.toInt().toString()
    else -> String.format(Locale.FRANCE, "%.1f", v)
}

@Composable
fun StatLine(label: String, value: String, color: Color = Cyan) {
    Row {
        androidx.compose.material3.Text("$label ", style = mono(9.sp, Dim, weight = FontWeight.Normal))
        androidx.compose.material3.Text(value, style = mono(10.sp, color))
    }
}

@Composable
fun Chip(label: String, on: Boolean, accent: Color = Cyan, onClick: () -> Unit) {
    val shape = CutCornerShape(topStart = 7.dp, bottomEnd = 7.dp)
    Box(
        Modifier.border(1.dp, accent.copy(alpha = if (on) 1f else 0.55f), shape)
            .background(if (on) accent.copy(alpha = 0.22f) else Panel, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        androidx.compose.material3.Text(label, style = mono(11.sp, if (on) Color.White else accent, glow = on))
    }
}

@Composable
fun ToolButton(t: Tool, on: Boolean, onClick: () -> Unit) {
    val shape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)
    val accent = if (t == Tool.HOLE || t == Tool.CLOUD) Magenta else Cyan
    Column(
        Modifier.width(78.dp)
            .border(if (on) 2.dp else 1.dp, accent.copy(alpha = if (on) 1f else 0.4f), shape)
            .background(if (on) accent.copy(alpha = 0.18f) else Panel, shape)
            .clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(30.dp)) {
            val c = center
            when (t) {
                Tool.ROCK -> drawCircle(Color(0xFF9A948C), size.minDimension * 0.16f, c)
                Tool.PLANET -> {
                    drawCircle(Color(0xFF3EC9C1).copy(alpha = 0.25f), size.minDimension * 0.38f, c)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFB8FFF8), Color(0xFF1C6E6A)), c + Offset(4f, -4f), size.minDimension * 0.4f), size.minDimension * 0.26f, c)
                }
                Tool.GIANT -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE6C0), Color(0xFF8A5A2A)), c + Offset(5f, -5f), size.minDimension * 0.5f), size.minDimension * 0.34f, c)
                    drawOval(Color(0xFFE8C9A0).copy(alpha = 0.8f), topLeft = Offset(c.x - size.width * 0.5f, c.y - size.height * 0.1f),
                        size = androidx.compose.ui.geometry.Size(size.width, size.height * 0.2f), style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                }
                Tool.STAR -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF6E6), Color(0xFFFFC45A).copy(alpha = 0.6f), Color.Transparent), c, size.minDimension * 0.5f), size.minDimension * 0.5f, c)
                    drawCircle(Color.White, size.minDimension * 0.15f, c)
                }
                Tool.HOLE -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC070), Color(0xFFFF7A30).copy(alpha = 0.4f), Color.Transparent), c, size.minDimension * 0.5f), size.minDimension * 0.5f, c)
                    drawCircle(Color.Black, size.minDimension * 0.22f, c)
                    drawCircle(Color(0xFFFFECC8), size.minDimension * 0.24f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
                }
                Tool.CLOUD -> {
                    val pts = listOf(-0.3f to -0.1f, 0.1f to -0.3f, 0.3f to 0.05f, -0.05f to 0.25f, -0.25f to 0.2f, 0.2f to 0.3f, 0f to 0f, -0.35f to -0.32f, 0.35f to -0.25f)
                    pts.forEachIndexed { i, (x, y) ->
                        drawCircle(if (i % 2 == 0) Color(0xFFFF5ACD) else Color(0xFFCFEFFF), 2.5f, c + Offset(x * size.width, y * size.height))
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        androidx.compose.material3.Text(t.label, style = mono(8.sp, if (on) Color.White else accent))
    }
}
