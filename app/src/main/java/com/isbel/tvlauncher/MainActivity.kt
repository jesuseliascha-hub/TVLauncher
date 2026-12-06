package com.isbel.tvlauncher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ---- CONFIGURACION ----
const val LAT = 10.23        // ubicacion para el clima (Open-Meteo, sin API key)
const val LON = -67.47
const val DOCK_APPS = 6      // cuantas apps favoritas se muestran en el dock

// Paquetes favoritos, en orden de prioridad. Si faltan, se completan con otras apps instaladas.
val FAVS = listOf(
    "com.google.android.youtube.tv",
    "com.netflix.ninja",
    "com.amazon.amazonvideo.livingroom",
    "com.disney.disneyplus",
    "com.spotify.tv.android",
    "com.plexapp.android",
    "com.android.vending"
)

data class App(val label: String, val pkg: String, val icon: ImageBitmap)
data class Tile(val title: String, val sub: String, val pkg: String)

// Para ampliar la galeria: agrega la imagen en res/drawable y una linea aqui.
data class Wall(val res: Int, val name: String)

val WALLS = listOf(
    Wall(R.drawable.bg_1, "Fondo 1"),
    Wall(R.drawable.bg_2, "Fondo 2"),
    Wall(R.drawable.bg_3, "Fondo 3")
)

val TILES = listOf(
    Tile("YouTube", "Continuar viendo", "com.google.android.youtube.tv"),
    Tile("Netflix", "Series y películas", "com.netflix.ninja"),
    Tile("Prime Video", "Destacado", "com.amazon.amazonvideo.livingroom"),
    Tile("Disney+", "Para toda la familia", "com.disney.disneyplus"),
    Tile("Play Store", "Descubre apps", "com.android.vending")
)

enum class Panel { NONE, DRAWER, WALLS }

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        setContent { Launcher(tick, prefs) }
    }
    override fun onResume() { super.onResume(); tick++ } // refresca apps al volver
}

// ---------------- Utilidades ----------------
fun Context.open(pkg: String) {
    val i = packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: packageManager.getLaunchIntentForPackage(pkg)
    i?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

fun Context.openSettings() {
    runCatching { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun Context.loadApps(): List<App> {
    val pm = packageManager
    fun q(cat: String) = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)
    return (q(Intent.CATEGORY_LEANBACK_LAUNCHER) + q(Intent.CATEGORY_LAUNCHER))
        .filter { it.activityInfo.packageName != packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName,
            it.loadIcon(pm).toBitmap(160, 160).asImageBitmap()) }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun T(s: String, size: TextUnit, w: FontWeight = FontWeight.Normal, a: Float = 1f) =
    BasicText(
        s, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = Color.White.copy(alpha = a), fontSize = size, fontWeight = w, textAlign = TextAlign.Center)
    )

// ---------------- LIQUID GLASS (ligero, sin blur) ----------------
// Solo degradados translucidos, brillo especular, borde con reflejo y sombra ligera.
// Todo el estado de foco se lee en la fase de dibujo, sin recomponer durante la animacion.
@Composable
fun Glass(
    modifier: Modifier = Modifier, shape: Shape, focus: () -> Float = { 0f }, dark: Boolean = false,
    elev: Dp = 10.dp, align: Alignment = Alignment.TopStart, content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier
            .graphicsLayer { val s = 1f + 0.08f * focus(); scaleX = s; scaleY = s }
            .shadow(elev, shape, false, Color.Black.copy(0.30f), Color.Black.copy(0.35f))
            .clip(shape)
            .drawWithContent {
                val f = focus()
                // Tinte base para legibilidad sobre cualquier fondo
                drawRect(Color(0xFF0B141F).copy(alpha = if (dark) 0.52f else 0.26f))
                // Cuerpo de cristal: degradado vertical translucido
                drawRect(Brush.verticalGradient(listOf(
                    Color.White.copy(0.20f + 0.10f * f), Color.White.copy(0.04f + 0.06f * f))))
                // Brillo especular superior
                drawRect(Brush.verticalGradient(
                    listOf(Color.White.copy(0.14f), Color.Transparent), endY = size.height * 0.45f))
                // Resplandor interno al enfocar
                if (f > 0.01f) drawRect(Brush.radialGradient(
                    listOf(Color.White.copy(0.40f * f), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.10f), radius = size.maxDimension * 0.75f))
                drawContent()
                // Borde especular fino: blanco 45% a blanco 10% a transparente
                drawOutline(
                    shape.createOutline(size, layoutDirection, this),
                    Brush.linearGradient(listOf(
                        Color.White.copy(0.45f + 0.45f * f), Color.White.copy(0.10f + 0.15f * f), Color.Transparent)),
                    style = Stroke((2.4f + 1.8f * f).dp.toPx())
                )
            },
        contentAlignment = align, content = content
    )
}

// Superficie de cristal enfocable con D-Pad (escala 1.08x, borde y brillo interno animados)
@Composable
fun GlassButton(
    modifier: Modifier, shape: Shape, onClick: () -> Unit,
    elev: Dp = 4.dp, align: Alignment = Alignment.Center, content: @Composable BoxScope.() -> Unit
) {
    var f by remember { mutableStateOf(false) }
    val g = animateFloatAsState(if (f) 1f else 0f, tween(200), label = "focus")
    Glass(
        modifier.onFocusChanged { f = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        shape, { g.value }, false, elev, align, content
    )
}

// ---------------- UI ----------------
@Composable
fun Launcher(tick: Int, prefs: SharedPreferences) {
    val ctx = LocalContext.current
    val apps by produceState(emptyList<App>(), tick) { value = withContext(Dispatchers.IO) { ctx.loadApps() } }
    val dockApps = remember(apps) {
        val fav = FAVS.mapNotNull { p -> apps.find { it.pkg == p } }
        (fav + apps.filter { a -> fav.none { it.pkg == a.pkg } }).take(DOCK_APPS)
    }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var sel by remember { mutableIntStateOf(prefs.getInt("wall", 0).coerceIn(WALLS.indices)) }
    val bmps = WALLS.map { ImageBitmap.imageResource(it.res) }
    val fr = remember { FocusRequester() }

    // Atras nunca cierra el launcher: solo cierra el panel abierto, y en la pantalla principal no hace nada
    BackHandler(true) { if (panel != Panel.NONE) panel = Panel.NONE }
    LaunchedEffect(panel) { delay(80); runCatching { fr.requestFocus() } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(sel, animationSpec = tween(700), label = "wall") { i ->
            Image(bmps[i], null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xB3000000))))

        ClockBlock(Modifier.align(Alignment.TopCenter).padding(top = 28.dp))

        when (panel) {
            Panel.NONE -> Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    TILES.forEachIndexed { i, t ->
                        val m = if (i == 0) Modifier.focusRequester(fr) else Modifier
                        GlassButton(m.size(160.dp, 90.dp), RoundedCornerShape(24.dp), { ctx.open(t.pkg) }, elev = 8.dp) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                T(t.title, 18.sp, FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                T(t.sub, 12.sp, a = 0.75f)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Dock(dockApps, ctx, { panel = Panel.WALLS }, { panel = Panel.DRAWER })
            }

            Panel.DRAWER -> Glass(Modifier.fillMaxSize().padding(32.dp), RoundedCornerShape(36.dp), dark = true, elev = 14.dp) {
                LazyVerticalGrid(
                    GridCells.Adaptive(116.dp), contentPadding = PaddingValues(32.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(apps, key = { _, a -> a.pkg }) { i, a ->
                        AppIcon(a, ctx, 72.dp, true, if (i == 0) Modifier.focusRequester(fr) else Modifier)
                    }
                }
            }

            Panel.WALLS -> Glass(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp).fillMaxWidth(0.72f),
                RoundedCornerShape(36.dp), dark = true, elev = 14.dp
            ) {
                Column(Modifier.padding(horizontal = 28.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    T("Fondos", 20.sp, FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    LazyRow(contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        itemsIndexed(WALLS) { i, w ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                val m = if (i == sel) Modifier.focusRequester(fr) else Modifier
                                GlassButton(m.size(190.dp, 107.dp), RoundedCornerShape(20.dp),
                                    { sel = i; prefs.edit().putInt("wall", i).apply() }) {
                                    Image(bmps[i], w.name, Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(16.dp)),
                                        contentScale = ContentScale.Crop)
                                    if (i == sel) Box(
                                        Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(CircleShape)
                                            .background(Color.Black.copy(0.55f)).padding(horizontal = 10.dp, vertical = 3.dp)
                                    ) { T("Activo", 11.sp) }
                                }
                                Spacer(Modifier.height(8.dp))
                                T(w.name, 13.sp, a = 0.9f)
                            }
                        }
                    }
                }
            }
        }
    }
}

// Jerarquia: clima (icono + temperatura), fecha en español, reloj gigante extra grueso y semitransparente
@Composable
fun ClockBlock(m: Modifier) {
    var now by remember { mutableStateOf(Date()) }
    var temp by remember { mutableStateOf("--") }
    var code by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(1000) } }
    LaunchedEffect(Unit) {
        while (true) {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val url = "https://api.open-meteo.com/v1/forecast?latitude=$LAT&longitude=$LON&current=temperature_2m,weather_code"
                    val txt = URL(url).openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }
                        .getInputStream().bufferedReader().readText()
                    val cur = JSONObject(txt).getJSONObject("current")
                    "${cur.getDouble("temperature_2m").roundToInt()}°C" to cur.getInt("weather_code")
                }.getOrDefault("--" to -1)
            }
            temp = r.first; code = r.second
            delay(30 * 60_000L)
        }
    }
    val es = Locale("es", "ES")
    val date = SimpleDateFormat("EEEE, d 'de' MMMM", es).format(now).replaceFirstChar { it.uppercase() }
    val soft = Shadow(Color.Black.copy(0.30f), Offset(0f, 5f), 22f)
    Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (code >= 0) WeatherIcon(code)
            BasicText(temp, style = TextStyle(
                color = Color.White.copy(0.95f), fontSize = 26.sp, fontWeight = FontWeight.Medium, shadow = soft))
        }
        Spacer(Modifier.height(2.dp))
        BasicText(date, style = TextStyle(
            color = Color.White.copy(0.90f), fontSize = 22.sp, fontWeight = FontWeight.Medium, shadow = soft))
        BasicText(SimpleDateFormat("HH:mm", es).format(now), style = TextStyle(
            brush = Brush.verticalGradient(listOf(Color.White.copy(0.78f), Color.White.copy(0.42f))),
            fontSize = 120.sp, fontWeight = FontWeight.ExtraBold, shadow = soft))
    }
}

// Iconos de clima dibujados con Canvas (codigos WMO de Open-Meteo)
@Composable
fun WeatherIcon(code: Int) = Canvas(Modifier.size(30.dp)) {
    val w = size.width; val c = Color.White.copy(0.95f); val sw = w * 0.07f
    fun cloud(dy: Float) {
        drawCircle(c, w * 0.17f, Offset(w * 0.34f, w * (0.52f + dy)))
        drawCircle(c, w * 0.22f, Offset(w * 0.54f, w * (0.45f + dy)))
        drawCircle(c, w * 0.16f, Offset(w * 0.72f, w * (0.55f + dy)))
        drawRoundRect(c, Offset(w * 0.20f, w * (0.52f + dy)), Size(w * 0.60f, w * 0.20f), CornerRadius(w * 0.10f))
    }
    when (code) {
        0 -> {
            drawCircle(c, w * 0.20f, center)
            for (k in 0 until 8) {
                val a = k * (Math.PI / 4).toFloat()
                drawLine(c, Offset(center.x + cos(a) * w * 0.32f, center.y + sin(a) * w * 0.32f),
                    Offset(center.x + cos(a) * w * 0.46f, center.y + sin(a) * w * 0.46f), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
        in 1..3, 45, 48 -> cloud(0f)
        in 51..67, in 80..82 -> {
            cloud(-0.12f)
            for (k in 0..2) drawLine(c, Offset(w * (0.34f + 0.18f * k), w * 0.72f),
                Offset(w * (0.30f + 0.18f * k), w * 0.90f), strokeWidth = sw, cap = StrokeCap.Round)
        }
        in 71..77, in 85..86 -> {
            cloud(-0.12f)
            for (k in 0..2) drawCircle(c, sw * 0.8f, Offset(w * (0.34f + 0.18f * k), w * (0.78f + (k % 2) * 0.08f)))
        }
        else -> {
            cloud(-0.12f)
            val bolt = Path().apply {
                moveTo(w * 0.52f, w * 0.62f); lineTo(w * 0.40f, w * 0.80f); lineTo(w * 0.50f, w * 0.80f)
                lineTo(w * 0.44f, w * 0.96f); lineTo(w * 0.64f, w * 0.74f); lineTo(w * 0.54f, w * 0.74f)
                lineTo(w * 0.60f, w * 0.62f); close()
            }
            drawPath(bolt, Color(0xFFFFD166))
        }
    }
}

@Composable
fun AppIcon(a: App, ctx: Context, size: Dp, label: Boolean, m: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlassButton(m.size(size), RoundedCornerShape(size * 0.28f), { ctx.open(a.pkg) }) {
            Image(a.icon, a.label, Modifier.fillMaxSize().padding(size * 0.12f), contentScale = ContentScale.Fit)
        }
        if (label) { Spacer(Modifier.height(10.dp)); T(a.label, 13.sp, a = 0.95f) }
    }
}

@Composable
fun RoundBtn(onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    GlassButton(Modifier.padding(horizontal = 4.dp).size(52.dp), CircleShape, onClick, content = content)

@Composable
fun GalleryIcon() = Canvas(Modifier.size(24.dp)) {
    val w = size.width; val t = 1.8.dp.toPx()
    drawRoundRect(Color.White, Offset(1.5.dp.toPx(), 3.dp.toPx()), Size(w - 3.dp.toPx(), w - 6.dp.toPx()),
        CornerRadius(4.dp.toPx()), style = Stroke(t))
    drawCircle(Color.White, 2.2.dp.toPx(), Offset(w * 0.68f, w * 0.36f))
    val p = Path().apply {
        moveTo(w * 0.14f, w * 0.78f); lineTo(w * 0.40f, w * 0.50f); lineTo(w * 0.58f, w * 0.68f)
        lineTo(w * 0.72f, w * 0.58f); lineTo(w * 0.86f, w * 0.78f)
    }
    drawPath(p, Color.White, style = Stroke(t, join = StrokeJoin.Round))
}

@Composable
fun GridIcon() = Canvas(Modifier.size(24.dp)) {
    val g = size.width / 3
    for (i in 0..2) for (j in 0..2)
        drawCircle(Color.White, 2.5.dp.toPx(), Offset(g * (i + 0.5f), g * (j + 0.5f)))
}

// Dock compacto y centrado: favoritas + botones fijos (Galeria, Todas las apps, Ajustes)
@Composable
fun Dock(apps: List<App>, ctx: Context, onWalls: () -> Unit, onDrawer: () -> Unit) {
    Glass(Modifier, RoundedCornerShape(50), dark = true, elev = 12.dp) {
        Row(
            Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            apps.forEach { AppIcon(it, ctx, 52.dp, false) }
            Box(Modifier.width(1.dp).height(36.dp).background(Color.White.copy(0.25f)))
            Row {
                RoundBtn(onWalls) { GalleryIcon() }                  // Galeria de fondos
                RoundBtn(onDrawer) { GridIcon() }                    // Todas las apps
                RoundBtn({ ctx.openSettings() }) { T("⚙", 24.sp) }   // Ajustes del TV
            }
        }
    }
}
