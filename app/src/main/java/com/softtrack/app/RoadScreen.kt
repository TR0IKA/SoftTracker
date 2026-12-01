package com.softtrack.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * «Путь» в настоящем 3D. Путь — лента, которая вьётся в пространстве (вбок и вверх-вниз), задачи лежат на ней по порядку.
 * Камера идёт по ленте и свободно облетает её по кругу: тянешь по вертикали — идёшь по дням (назад прошлые, вперёд будущие),
 * по горизонтали — крутишь камеру на 360°, щипок — ближе и дальше.
 * Невыполненная задача — маячок. Когда её отмечаешь, на её месте рождается своя уникальная планета.
 */
private const val STEP = 210f           // расстояние между задачами дня вдоль пути
private const val GATE = 170f           // от отметки дня до первой задачи
private const val LOOK = 240f           // камера смотрит на точку пути на столько впереди себя
private const val PITCH = 0.42f         // наклон камеры вниз, рад
private const val TAU = 6.2831855f
private const val PAST = 60
private const val FUTURE = 21
private const val HALF_W = 46f          // половина ширины ленты

private fun pathX(t: Float): Float = 150f * sin(t / 330f) + 60f * sin(t / 137f + 1.3f)
private fun pathY(t: Float): Float = 70f * sin(t / 450f + 0.6f) + 25f * sin(t / 190f)
private fun pathDX(t: Float): Float = 150f / 330f * cos(t / 330f) + 60f / 137f * cos(t / 137f + 1.3f)

private class DayInfo(val date: LocalDate, val offset: Int, val startY: Float, val len: Float)
private class Node(val key: String, val habit: Habit, val day: LocalDate, val wy: Float, val done: Boolean, val kind: Int, val pos: Int)
private class Stop(val wy: Float, val lit: Boolean)
private class World(val days: List<DayInfo>, val nodes: List<Node>, val stops: List<Stop>, val minY: Float, val maxY: Float)

private fun buildWorld(snap: Snapshot, today: LocalDate): World {
    val offs = (-PAST..FUTURE).toList()
    val lists = offs.map { o ->
        val d = today.plusDays(o.toLong())
        snap.habits
            .filter { !it.archived && it.isGood && snap.isScheduled(it, d) }
            .sortedWith(compareBy<Habit>({ snap.reminderMinutes(it, d) ?: 1440 }, { it.title }))
    }
    val lens = lists.map { if (it.isEmpty()) 200f else GATE + it.size * STEP }
    val starts = FloatArray(offs.size)
    for (i in PAST + 1 until offs.size) starts[i] = starts[i - 1] + lens[i - 1]
    for (i in PAST - 1 downTo 0) starts[i] = starts[i + 1] - lens[i]
    val days = ArrayList<DayInfo>()
    val nodes = ArrayList<Node>()
    val stops = ArrayList<Stop>()
    for (i in offs.indices) {
        val o = offs[i]
        val d = today.plusDays(o.toLong())
        days.add(DayInfo(d, o, starts[i], lens[i]))
        stops.add(Stop(starts[i], o <= 0))
        lists[i].forEachIndexed { j, hb ->
            val wy = starts[i] + GATE + j * STEP
            val done = snap.isDone(hb, d)
            nodes.add(Node("${hb.id}:${d.toEpochDay()}", hb, d, wy, done, if (o < 0) -1 else if (o == 0) 0 else 1, j))
            stops.add(Stop(wy, done))
        }
    }
    return World(days, nodes, stops, starts[0] - 160f, starts[offs.size - 1] + lens[offs.size - 1] + 100f)
}

private fun dayLabel(d: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, d)) {
    0L -> "Сегодня"
    -1L -> "Вчера"
    -2L -> "Позавчера"
    1L -> "Завтра"
    else -> d.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale("ru")))
}


private class Motion {
    var vt = 0f
    var vyaw = 0f
    var touching = false
    var lastMove = 0L
    var hasTarget = false
    var tt = 0f
    var tyaw = 0f
}

/** Камера: позиция, базис (вправо/вверх/вперёд) и параметры экрана. */
private class Cam(
    val px: Float, val py: Float, val pz: Float,
    val rx: Float, val rz: Float,
    val ux: Float, val uy: Float, val uz: Float,
    val fx: Float, val fy: Float, val fz: Float,
    val f: Float, val cx: Float, val cy: Float
) {
    /** out: [0]=x экрана, [1]=y экрана, [2]=глубина, [3]=масштаб px на единицу мира. */
    fun project(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        val dx = x - px
        val dy = y - py
        val dz = z - pz
        val vz = dx * fx + dy * fy + dz * fz
        if (vz < 25f) return false
        val vx = dx * rx + dz * rz
        val vy = dx * ux + dy * uy + dz * uz
        val k = f / vz
        out[0] = cx + vx * k
        out[1] = cy - vy * k
        out[2] = vz
        out[3] = k
        return true
    }

    /** Направление без смещения (небо): только поворот камеры. */
    fun projectDir(dx: Float, dy: Float, dz: Float, out: FloatArray): Boolean {
        val vz = dx * fx + dy * fy + dz * fz
        if (vz < 0.05f) return false
        val vx = dx * rx + dz * rz
        val vy = dx * ux + dy * uy + dz * uz
        out[0] = cx + vx / vz * f
        out[1] = cy - vy / vz * f
        out[2] = vz
        return true
    }
}

private fun makeCam(t: Float, yaw: Float, dist: Float, w: Float, h: Float): Cam {
    val tt = t + LOOK
    val tx = pathX(tt)
    val ty = pathY(tt)
    val a = atan2(pathDX(t), 1f) + yaw
    val cp = cos(PITCH)
    val sp = sin(PITCH)
    val px = tx - sin(a) * dist * cp
    val py = ty + dist * sp
    val pz = tt - cos(a) * dist * cp
    var fx = tx - px
    var fy = ty - py
    var fz = tt - pz
    val fl = sqrt(fx * fx + fy * fy + fz * fz)
    fx /= fl; fy /= fl; fz /= fl
    var rx = fz
    var rz = -fx
    val rl = sqrt(rx * rx + rz * rz)
    rx /= rl; rz /= rl
    val ux = fy * rz
    val uy = fz * rx - fx * rz
    val uz = -fy * rx
    return Cam(px, py, pz, rx, rz, ux, uy, uz, fx, fy, fz, w * 0.95f, w / 2f, h * 0.42f)
}

private fun litAt(stops: List<Stop>, t: Float): Boolean {
    var lo = 0
    var hi = stops.size - 1
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (stops[mid].wy <= t) { ans = mid; lo = mid + 1 } else hi = mid - 1
    }
    return ans >= 0 && stops[ans].lit
}

private fun wrapRel(v: Float, period: Float): Float = v - period * floor(v / period + 0.5f)

private class SkyStar(val dx: Float, val dy: Float, val dz: Float, val size: Float, val tw: Float, val warm: Float)
private class Dust(val x: Float, val y: Float, val z: Float, val s: Float)
private class NodeP(val n: Node, val sx: Float, val sy: Float, val vz: Float, val k: Float, val rw: Float, val spec: Spec)

// ---------- уникальные планеты ----------

private class Feat(val lon: Float, val lat: Float, val size: Float, val k: Int)

private class Spec(
    val type: Int, val c1: Color, val c2: Color, val c3: Color, val radius: Float,
    val ring: Boolean, val ringColor: Color, val moons: Int, val rotSpeed: Float, val feats: List<Feat>
)

private fun hsv(h: Float, s: Float, v: Float): Color = Color.hsv(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))

/** Вид планеты определяется только числом seed: у каждой выполненной задачи он свой. */
private fun specFor(seed: Long): Spec {
    val r = java.util.Random(seed * 7919L + 13L)
    val type = r.nextInt(6)
    val hue = r.nextFloat() * 360f
    val colors: Triple<Color, Color, Color> = when (type) {
        0, 5 -> Triple(hsv(hue, 0.45f, 0.85f), hsv(hue + 18f, 0.55f, 0.52f), hsv(hue - 15f, 0.3f, 0.97f))
        1 -> {
            val hh = 15f + r.nextFloat() * 30f
            Triple(hsv(hh, 0.35f, 0.62f), hsv(hh, 0.45f, 0.34f), hsv(hh + 8f, 0.2f, 0.82f))
        }
        2 -> Triple(hsv(195f + r.nextFloat() * 30f, 0.22f, 0.96f), hsv(210f, 0.38f, 0.72f), Color.White)
        3 -> Triple(hsv(205f + r.nextFloat() * 20f, 0.72f, 0.72f), hsv(105f + r.nextFloat() * 35f, 0.5f, 0.6f), Color.White)
        else -> Triple(hsv(8f, 0.6f, 0.26f), hsv(22f + r.nextFloat() * 12f, 0.95f, 1f), hsv(40f, 0.8f, 1f))
    }
    val feats = ArrayList<Feat>()
    when (type) {
        0, 5 -> for (i in 0 until 6 + r.nextInt(3)) feats.add(Feat(0f, -0.85f + i * 0.24f + r.nextFloat() * 0.08f, 0.1f + r.nextFloat() * 0.16f, r.nextInt(2)))
        1 -> for (i in 0 until 9) feats.add(Feat(r.nextFloat() * TAU, -0.7f + r.nextFloat() * 1.4f, 0.09f + r.nextFloat() * 0.15f, 0))
        2 -> for (i in 0 until 6) feats.add(Feat(r.nextFloat() * TAU, -0.7f + r.nextFloat() * 1.4f, 0.25f + r.nextFloat() * 0.3f, r.nextInt(6)))
        3 -> {
            for (i in 0 until 6) feats.add(Feat(r.nextFloat() * TAU, -0.65f + r.nextFloat() * 1.3f, 0.2f + r.nextFloat() * 0.25f, 0))
            for (i in 0 until 4) feats.add(Feat(r.nextFloat() * TAU, -0.75f + r.nextFloat() * 1.5f, 0.28f + r.nextFloat() * 0.2f, 1))
        }
        else -> for (i in 0 until 7) feats.add(Feat(r.nextFloat() * TAU, -0.7f + r.nextFloat() * 1.4f, 0.25f + r.nextFloat() * 0.3f, r.nextInt(8)))
    }
    return Spec(
        type, colors.first, colors.second, colors.third, 0.29f + r.nextFloat() * 0.13f,
        type == 5 || r.nextFloat() < 0.22f, lerp(colors.third, colors.first, 0.3f), r.nextInt(3), 0.4f + r.nextFloat() * 1.3f, feats
    )
}


private val ink0 = Color(0xFF080A1C)

private fun DrawScope.sphere(c: Offset, r: Float, col: Color, lit: Float) {
    drawCircle(
        Brush.radialGradient(
            listOf(lerp(col, Color.White, lit), col, lerp(col, Color.Black, 0.82f)),
            center = Offset(c.x - r * 0.4f, c.y - r * 0.42f), radius = r * 1.8f
        ),
        radius = r, center = c
    )
}

/** Кольцо лежит горизонтально в мире, поэтому его сплюснутость зависит только от высоты камеры (tilt). */
private fun DrawScope.drawRing(c: Offset, r: Float, color: Color, back: Boolean, wide: Float, tilt: Float) {
    val rx = r * wide
    val ry = r * wide * tilt
    val path = Path()
    val from = if (back) 180f else 0f
    var first = true
    var a = from
    while (a <= from + 180f) {
        val rad = a * PI.toFloat() / 180f
        val x = c.x + rx * cos(rad)
        val y = c.y + ry * sin(rad)
        if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
        a += 6f
    }
    drawPath(path, color.copy(alpha = if (back) 0.35f else 0.85f), style = Stroke(width = 2f * density, cap = StrokeCap.Round))
}

/** Планета в плоском «мультяшном» стиле: жёсткая тень, свет с направления солнца (lx, ly), особенности поверхности вращаются. */
private fun DrawScope.drawPlanet(c: Offset, r: Float, sp: Spec, ph: Float, glow: Color, lx: Float, ly: Float, tilt: Float) {
    val rot = ph * TAU * sp.rotSpeed
    drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.28f), Color.Transparent), center = c, radius = r * 2.6f), radius = r * 2.6f, center = c)
    if (sp.ring) drawRing(c, r, sp.ringColor, back = true, wide = 1.9f, tilt = tilt)
    drawCircle(lerp(sp.c1, ink0, 0.58f), r, c)
    val circle = Path().apply { addOval(Rect(c.x - r, c.y - r, c.x + r, c.y + r)) }
    val litC = Offset(c.x + lx * r * 0.32f, c.y + ly * r * 0.32f)
    clipPath(circle) {
        drawCircle(sp.c1, r * 1.02f, litC)
        when (sp.type) {
            0, 5 -> for (f in sp.feats) {
                val y = c.y + f.lat * r
                val hh = f.size * r
                drawRect(sp.c2.copy(alpha = if (f.k == 0) 0.55f else 0.32f), Offset(c.x - r, y - hh / 2f), Size(2f * r, hh))
                val bx = c.x + sin(rot * 1.3f + f.lat * 5f) * r * 0.55f
                drawOval(sp.c3.copy(alpha = 0.25f), Offset(bx - r * 0.4f, y - hh * 0.3f), Size(r * 0.8f, hh * 0.6f))
            }
            else -> for (f in sp.feats) {
                val ang = f.lon + rot
                val ca = cos(ang)
                if (ca < -0.15f) continue
                val sc = maxOf(0.25f, ca)
                val x = c.x + sin(ang) * r * sqrt(1f - f.lat * f.lat)
                val y = c.y + f.lat * r
                val fr = f.size * r * sc
                when (sp.type) {
                    1 -> {
                        drawCircle(sp.c2.copy(alpha = 0.6f), fr, Offset(x, y))
                        drawCircle(sp.c3.copy(alpha = 0.3f), fr, Offset(x - fr * 0.1f, y - fr * 0.1f), style = Stroke(1.1f * density))
                    }
                    2 -> {
                        val a2 = f.k * 1.05f
                        val len = fr * 1.8f
                        drawLine(sp.c2.copy(alpha = 0.65f), Offset(x, y), Offset(x + cos(a2) * len, y + sin(a2) * len), strokeWidth = 1.3f * density)
                    }
                    3 -> {
                        if (f.k == 0) {
                            drawOval(sp.c2.copy(alpha = 0.92f), Offset(x - fr, y - fr * 0.7f), Size(fr * 2f, fr * 1.4f))
                        } else {
                            drawOval(Color.White.copy(alpha = 0.42f), Offset(x - fr * 1.3f, y - fr * 0.3f), Size(fr * 2.6f, fr * 0.6f))
                        }
                    }
                    else -> {
                        val a2 = f.k * 0.8f
                        val len = fr * 2f
                        val e = Offset(x + cos(a2) * len, y + sin(a2) * len)
                        drawLine(sp.c2.copy(alpha = 0.3f), Offset(x, y), e, strokeWidth = 4.5f * density, cap = StrokeCap.Round)
                        drawLine(sp.c3.copy(alpha = 0.95f), Offset(x, y), e, strokeWidth = 1.6f * density, cap = StrokeCap.Round)
                    }
                }
            }
        }
        if (sp.type == 2) drawCircle(Color.White.copy(alpha = 0.55f), r * 0.5f, Offset(c.x, c.y - r * 0.98f))
        // вторая ступень тени поверх деталей: всё, что вне освещённого круга, темнее
        val lit = Path().apply { addOval(Rect(litC.x - r * 1.02f, litC.y - r * 1.02f, litC.x + r * 1.02f, litC.y + r * 1.02f)) }
        clipPath(lit, ClipOp.Difference) { drawCircle(ink0.copy(alpha = 0.55f), r * 1.1f, c) }
        drawCircle(Color.White.copy(alpha = 0.2f), r * 0.36f, Offset(c.x + lx * r * 0.5f, c.y + ly * r * 0.5f))
    }
    drawCircle(lerp(sp.c3, Color.White, 0.3f).copy(alpha = 0.45f), radius = r, center = c, style = Stroke(1.3f * density))
    if (sp.ring) drawRing(c, r, sp.ringColor, back = false, wide = 1.9f, tilt = tilt)
    for (i in 0 until sp.moons) {
        val ang = ph * TAU * (1.4f + i * 0.7f) + i * 2.1f
        val mc = Offset(c.x + cos(ang) * r * (1.9f + i * 0.4f), c.y + sin(ang) * r * tilt * (1.9f + i * 0.4f))
        val front = sin(ang) >= 0f
        drawCircle(Color(0xFFD7DAE4).copy(alpha = if (front) 0.95f else 0.5f), radius = r * (0.13f + 0.03f * i), center = mc)
    }
}

private fun DrawScope.drawBeacon(c: Offset, r: Float, kind: Int, col: Color, ph: Float, alpha: Float, pos: Int) {
    when (kind) {
        0 -> {
            val pulse = 0.5f + 0.5f * sin(TAU * ph * 2f + pos)
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = (0.25f + 0.25f * pulse) * alpha), Color.Transparent), center = c, radius = r * 4f), radius = r * 4f, center = c)
            sphere(c, r, col, 0.5f)
            for (k in 0..1) {
                val t = (ph * 3f + k * 0.5f) % 1f
                drawCircle(col.copy(alpha = (1f - t) * 0.5f * alpha), radius = r * (1.4f + 2.2f * t), center = c, style = Stroke(1.3f * density))
            }
        }
        -1 -> {
            val g = Color(0xFF8A8FA0)
            drawCircle(g.copy(alpha = 0.3f * alpha), radius = r * 0.95f, center = c)
            drawLine(g.copy(alpha = 0.6f * alpha), Offset(c.x - r * 0.4f, c.y - r * 0.4f), Offset(c.x + r * 0.4f, c.y + r * 0.4f), strokeWidth = 1.4f * density)
            drawLine(g.copy(alpha = 0.6f * alpha), Offset(c.x + r * 0.4f, c.y - r * 0.4f), Offset(c.x - r * 0.4f, c.y + r * 0.4f), strokeWidth = 1.4f * density)
        }
        else -> {
            drawCircle(col.copy(alpha = 0.3f * alpha), radius = r, center = c, style = Stroke(1.2f * density))
            drawCircle(col.copy(alpha = 0.3f * alpha), radius = r * 0.25f, center = c)
        }
    }
}


// ---------- экран ----------

@Composable
fun RoadScreen(
    snap: Snapshot, today: LocalDate, p: Palette, a: Actions, fx: Fx,
    selected: String?, onSelect: (String?) -> Unit
) {
    val density = LocalDensity.current.density
    val world = remember(snap, today) { buildWorld(snap, today) }
    val todayNodes = world.nodes.filter { it.kind == 0 }
    val scope = rememberCoroutineScope()

    var w by remember { mutableFloatStateOf(1f) }
    var h by remember { mutableFloatStateOf(1f) }
    var camT by remember { mutableFloatStateOf(0f) }
    var yaw by remember { mutableFloatStateOf(0f) }
    var dist by remember { mutableFloatStateOf(560f) }
    val m = remember { Motion() }

    fun focusOnToday(smooth: Boolean) {
        val n = todayNodes.firstOrNull { !it.done } ?: todayNodes.lastOrNull()
        val t = ((n?.wy ?: 0f) - LOOK).coerceIn(world.minY, world.maxY)
        if (smooth) {
            m.tt = t
            m.tyaw = TAU * (yaw / TAU).roundToInt()
            m.hasTarget = true
        } else {
            camT = t
            yaw = 0f
        }
    }
    LaunchedEffect(world.nodes.size, today) { focusOnToday(false) }

    // выбор задачи: камера плавно подъезжает к ней
    LaunchedEffect(selected) {
        val n = world.nodes.firstOrNull { it.key == selected }
        if (n != null) {
            m.tt = (n.wy - LOOK).coerceIn(world.minY, world.maxY)
            m.tyaw = yaw
            m.hasTarget = true
        }
    }

    // физика камеры: небольшая инерция после броска и плавный доезд до цели
    LaunchedEffect(world) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
            last = now
            val nowMs = System.nanoTime() / 1_000_000L
            if (m.touching) {
                if (nowMs - m.lastMove > 90L) { m.vt = 0f; m.vyaw = 0f }
            } else if (m.hasTarget) {
                val k = 1f - exp(-dt * 6f)
                camT += (m.tt - camT) * k
                yaw += (m.tyaw - yaw) * k
                if (abs(m.tt - camT) < 1.5f && abs(m.tyaw - yaw) < 0.01f) m.hasTarget = false
            } else if (abs(m.vt) + abs(m.vyaw) * 200f > 12f) {
                camT = (camT + m.vt * 0.6f * dt).coerceIn(world.minY, world.maxY)
                yaw += m.vyaw * 0.6f * dt
                val decay = exp(-dt * 4.5f)
                m.vt *= decay
                m.vyaw *= decay
            } else {
                m.vt = 0f
                m.vyaw = 0f
            }
        }
    }

    val phaseState: State<Float> = if (fx.level > 0) {
        val t = rememberInfiniteTransition(label = "road")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart), label = "road-phase")
    } else {
        remember { mutableStateOf(0.25f) }
    }

    val sky = remember {
        val r = java.util.Random(11L)
        List(320) {
            var x = r.nextGaussian().toFloat(); var y = r.nextGaussian().toFloat(); var z = r.nextGaussian().toFloat()
            val l = sqrt(x * x + y * y + z * z).coerceAtLeast(0.01f)
            x /= l; y /= l; z /= l
            SkyStar(x, y, z, r.nextFloat(), r.nextFloat(), r.nextFloat())
        }
    }
    val dust = remember {
        val r = java.util.Random(23L)
        List(90) { Dust((r.nextFloat() - 0.5f) * 1800f, (r.nextFloat() - 0.5f) * 1000f, r.nextFloat() * 2400f, r.nextFloat()) }
    }

    // общая камера на этот кадр: плавное покачивание даёт ощущение жизни
    val camS by remember(world) {
        derivedStateOf {
            val sway = if (fx.level > 0) 0.035f * sin(TAU * phaseState.value) else 0f
            makeCam(camT, yaw + sway, dist, w, h)
        }
    }

    // анимации рождения планет и вспышки: живут отдельно от композиции
    val spawn = remember { mutableStateMapOf<String, Float>() }
    val burst = remember { mutableStateMapOf<String, Float>() }
    val prevDone = remember { HashMap<String, Boolean>() }
    LaunchedEffect(world) {
        for (n in world.nodes) {
            val was = prevDone[n.key]
            if (was != null && n.done && !was) {
                val key = n.key
                scope.launch { animate(0f, 1f, animationSpec = spring(dampingRatio = 0.4f, stiffness = 140f)) { v, _ -> spawn[key] = v } }
                scope.launch {
                    animate(0f, 1f, animationSpec = tween(1000, easing = FastOutSlowInEasing)) { v, _ -> burst[key] = v }
                    burst.remove(key)
                }
            } else if (was != null && !n.done && was) {
                spawn[n.key] = 0f
            }
            prevDone[n.key] = n.done
        }
    }

    val visibleNodes by remember(world) {
        derivedStateOf { world.nodes.filter { it.wy > camT - 1500f && it.wy < camT + 2300f } }
    }
    val visibleDays by remember(world) {
        derivedStateOf { world.days.filter { it.startY > camT - 1500f && it.startY < camT + 2300f } }
    }
    val labelNodes by remember(world) {
        derivedStateOf { world.nodes.filter { abs(it.wy - (camT + LOOK)) < 900f }.sortedBy { abs(it.wy - (camT + LOOK)) }.take(10) }
    }
    val chipText by remember(world) {
        derivedStateOf {
            val d = world.days.lastOrNull { it.startY <= camT + LOOK + 100f } ?: world.days.first()
            val ns = world.nodes.filter { it.day == d.date }
            val label = dayLabel(d.date, today)
            if (ns.isEmpty()) "$label · задач нет" else "$label · ${ns.count { it.done }} из ${ns.size}"
        }
    }

    val specs = remember(world) { HashMap<String, Spec>() }
    fun specOf(n: Node): Spec = specs.getOrPut(n.key) { specFor(n.habit.id * 100003L + n.day.toEpochDay()) }

    val shown = remember { mutableStateOf<Node?>(null) }
    val selNode = world.nodes.firstOrNull { it.key == selected }
    if (selNode != null) shown.value = selNode

    // положение задачи в мире: на ленте, чуть выше неё
    fun nodeWorld(n: Node, ph: Float, rw: Float): FloatArray {
        val bob = sin(TAU * ph * 2f + n.pos * 1.7f) * 4f
        return floatArrayOf(pathX(n.wy), pathY(n.wy) + rw * 1.3f + 8f + bob, n.wy)
    }
    fun projectNodes(cam: Cam, ph: Float): List<NodeP> {
        val out = FloatArray(4)
        val res = ArrayList<NodeP>()
        for (n in visibleNodes) {
            val sp = specOf(n)
            val rw = if (n.done || (spawn[n.key] ?: 0f) > 0.02f) 15f + sp.radius * 55f else 11f
            val pos = nodeWorld(n, ph, rw)
            if (cam.project(pos[0], pos[1], pos[2], out)) res.add(NodeP(n, out[0], out[1], out[2], out[3], rw, sp))
        }
        res.sortByDescending { it.vz }
        return res
    }

    Box(
        Modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { w = it.width.toFloat(); h = it.height.toFloat() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    m.touching = true
                    m.hasTarget = false
                    do {
                        val ev = awaitPointerEvent()
                    } while (ev.changes.any { it.pressed })
                    m.touching = false
                }
            }
            .pointerInput(world) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    val nowMs = System.nanoTime() / 1_000_000L
                    val dt = (nowMs - m.lastMove).coerceIn(8L, 100L) / 1000f
                    m.lastMove = nowMs
                    val dT = pan.y * 0.9f * (dist / 560f)
                    val dY = -pan.x * 0.0055f
                    m.vt = m.vt * 0.55f + (dT / dt) * 0.45f
                    m.vyaw = m.vyaw * 0.55f + (dY / dt) * 0.45f
                    camT = (camT + dT).coerceIn(world.minY, world.maxY)
                    yaw += dY
                    dist = (dist / zoomChange).coerceIn(300f, 950f)
                }
            }
            .pointerInput(world) {
                detectTapGestures { off ->
                    val cam = camS
                    var best: NodeP? = null
                    for (np in projectNodes(cam, phaseState.value)) {
                        val dx = np.sx - off.x
                        val dy = np.sy - off.y
                        val rad = maxOf(np.rw * np.k * 1.5f, 34f * density)
                        if (dx * dx + dy * dy <= rad * rad && (best == null || np.vz < best.vz)) best = np
                    }
                    val b = best
                    if (b == null) onSelect(null) else onSelect(if (selected == b.n.key) null else b.n.key)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cam = camS
            val ph = phaseState.value
            val out = FloatArray(4)
            val accent = p.road ?: p.accent
            val tint = p.stars ?: Color.White

            // небо: туманности и звёзды на бесконечности, поворачиваются вместе с камерой
            val nebula = p.bgPlanet ?: p.accent
            val nebDirs = listOf(
                floatArrayOf(0.6f, 0.25f, 0.75f), floatArrayOf(-0.75f, 0.2f, 0.6f), floatArrayOf(0.1f, 0.7f, -0.7f),
                floatArrayOf(-0.5f, -0.3f, -0.8f), floatArrayOf(0.85f, -0.2f, -0.5f), floatArrayOf(-0.1f, 0.95f, 0.3f)
            )
            val nebCols = listOf(nebula, lerp(nebula, Color(0xFFB03F90), 0.5f), Color(0xFF2A4BA0), Color(0xFF2A8A8A), lerp(nebula, Color.White, 0.2f), Color(0xFF5A3A9A))
            for (i in nebDirs.indices) {
                val d = nebDirs[i]
                val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                if (cam.projectDir(d[0] / l, d[1] / l, d[2] / l, out)) {
                    val c = Offset(out[0], out[1])
                    val rad = size.width * 0.8f
                    drawCircle(Brush.radialGradient(listOf(nebCols[i].copy(alpha = 0.16f), Color.Transparent), center = c, radius = rad), radius = rad, center = c)
                }
            }
            for (s in sky) {
                if (cam.projectDir(s.dx, s.dy, s.dz, out)) {
                    val tw = 0.5f + 0.5f * abs(sin(TAU * (ph * 2f + s.tw)))
                    val c = Offset(out[0], out[1])
                    if (c.x < -20f || c.x > size.width + 20f || c.y < -20f || c.y > size.height + 20f) continue
                    val col = lerp(tint, Color(0xFFFFE2B8), s.warm * 0.5f)
                    if (s.size > 0.92f) drawStar(c, (3f + s.size * 3f) * density, 0.4f + 0.5f * tw, col)
                    else drawCircle(col.copy(alpha = (0.25f + 0.55f * s.size) * (0.5f + 0.5f * tw)), radius = (0.5f + s.size * 1.1f) * density, center = c)
                }
            }
            // комета раз в несколько секунд
            val ct = (ph * 2f) % 1f
            if (ct in 0.6f..0.74f) {
                val u = (ct - 0.6f) / 0.14f
                val head = Offset(size.width * (0.95f - 0.65f * u), size.height * (0.08f + 0.28f * u))
                val tail = Offset(head.x + size.width * 0.2f, head.y - size.height * 0.05f)
                drawLine(Brush.linearGradient(listOf(tint.copy(alpha = 0.9f * (1f - u)), Color.Transparent), start = head, end = tail), head, tail, strokeWidth = 2f * density, cap = StrokeCap.Round)
                drawCircle(tint.copy(alpha = 1f - u), radius = 2.2f * density, center = head)
            }

            // лента пути в перспективе
            val t0 = (camT - 1400f).coerceAtLeast(world.minY - 200f)
            val t1 = minOf(camT + 2200f, world.maxY + 200f)
            val n = ((t1 - t0) / 40f).toInt() + 1
            val lx = FloatArray(n); val ly = FloatArray(n); val rx = FloatArray(n); val ry = FloatArray(n)
            val dep = FloatArray(n); val kk = FloatArray(n); val ok = BooleanArray(n); val lit = BooleanArray(n)
            val surface = lerp(p.panel2, accent, 0.12f)
            for (i in 0 until n) {
                val t = t0 + i * 40f
                val x = pathX(t); val y = pathY(t)
                val dx = pathDX(t)
                val nl = sqrt(1f + dx * dx)
                val nx = 1f / nl; val nz = -dx / nl
                var good = cam.project(x - nx * HALF_W, y, t - nz * HALF_W, out)
                lx[i] = out[0]; ly[i] = out[1]
                val d1 = out[2]; val k1 = out[3]
                good = good && cam.project(x + nx * HALF_W, y, t + nz * HALF_W, out)
                rx[i] = out[0]; ry[i] = out[1]
                dep[i] = (d1 + out[2]) / 2f; kk[i] = (k1 + out[3]) / 2f
                ok[i] = good
                lit[i] = litAt(world.stops, t)
            }
            val order = (0 until n - 1).filter { ok[it] && ok[it + 1] }.sortedByDescending { dep[it] }
            for (i in order) {
                val fog = (1.15f - dep[i] / 3400f).coerceIn(0.08f, 1f)
                val quad = Path()
                quad.moveTo(lx[i], ly[i]); quad.lineTo(lx[i + 1], ly[i + 1]); quad.lineTo(rx[i + 1], ry[i + 1]); quad.lineTo(rx[i], ry[i]); quad.close()
                drawPath(quad, surface.copy(alpha = 0.34f * fog))
                if (i % 3 == 0) drawLine(accent.copy(alpha = 0.16f * fog), Offset(lx[i], ly[i]), Offset(rx[i], ry[i]), strokeWidth = 1.1f * density)
                val wEdge = (2.4f * kk[i]).coerceIn(1f * density, 4.5f * density)
                val ea = (if (lit[i]) 0.95f else 0.38f) * fog
                if (lit[i]) {
                    drawLine(accent.copy(alpha = 0.14f * fog), Offset(lx[i], ly[i]), Offset(lx[i + 1], ly[i + 1]), strokeWidth = wEdge * 3.2f, cap = StrokeCap.Round)
                    drawLine(accent.copy(alpha = 0.14f * fog), Offset(rx[i], ry[i]), Offset(rx[i + 1], ry[i + 1]), strokeWidth = wEdge * 3.2f, cap = StrokeCap.Round)
                }
                drawLine(accent.copy(alpha = ea), Offset(lx[i], ly[i]), Offset(lx[i + 1], ly[i + 1]), strokeWidth = wEdge, cap = StrokeCap.Round)
                drawLine(accent.copy(alpha = ea), Offset(rx[i], ry[i]), Offset(rx[i + 1], ry[i + 1]), strokeWidth = wEdge, cap = StrokeCap.Round)
            }
            // огоньки бегут по осевой линии
            if (fx.level > 0) {
                var i = 0
                while (i < n) {
                    if (ok[i] && lit[i]) {
                        val fl = 0.5f + 0.5f * sin(TAU * (ph * 3f - (t0 + i * 40f) / 220f))
                        val cx = (lx[i] + rx[i]) / 2f
                        val cy = (ly[i] + ry[i]) / 2f
                        drawCircle(accent.copy(alpha = 0.7f * fl * (1.15f - dep[i] / 3400f).coerceIn(0.08f, 1f)), radius = (1.4f * kk[i]).coerceIn(0.8f * density, 3.5f * density), center = Offset(cx, cy))
                    }
                    i += 2
                }
            }

            // кольца-отметки дней: поперёк пути
            for (d in visibleDays) {
                val t = d.startY
                val x = pathX(t); val y = pathY(t)
                val dx = pathDX(t)
                val nl = sqrt(1f + dx * dx)
                val nx = 1f / nl; val nz = -dx / nl
                val rr = 100f
                val ring = Path()
                var first = true
                var any = false
                var avgD = 0f
                for (s in 0..36) {
                    val a = s * TAU / 36f
                    val ox = nx * cos(a) * rr
                    val oz = nz * cos(a) * rr
                    val oy = sin(a) * rr
                    if (cam.project(x + ox, y + oy + rr * 0.1f, t + oz, out)) {
                        if (first) { ring.moveTo(out[0], out[1]); first = false } else ring.lineTo(out[0], out[1])
                        any = true
                        avgD += out[2]
                    } else first = true
                }
                if (any) {
                    val fog = (1.15f - (avgD / 37f) / 3400f).coerceIn(0.08f, 1f)
                    val today0 = d.offset == 0
                    drawPath(ring, accent.copy(alpha = (if (today0) 0.85f else 0.35f) * fog), style = Stroke(width = (if (today0) 2.6f else 1.4f) * density))
                }
            }

            // пыль рядом с камерой: параллакс и ощущение скорости
            for (ds in dust) {
                val x = cam.px + wrapRel(ds.x - cam.px, 1800f)
                val y = cam.py + wrapRel(ds.y + 100f - cam.py, 1000f)
                val z = cam.pz + wrapRel(ds.z - cam.pz, 2400f)
                if (cam.project(x, y, z, out) && out[2] > 90f) {
                    val a2 = (0.1f + 0.35f * ds.s) * (1f - (out[2] / 2400f).coerceIn(0f, 0.9f))
                    drawCircle(tint.copy(alpha = a2), radius = (0.7f * out[3]).coerceIn(0.5f * density, 2.4f * density), center = Offset(out[0], out[1]))
                }
            }

            // задачи: дальние первыми
            val lightW = floatArrayOf(-0.45f, 0.8f, -0.4f)
            val ll = sqrt(lightW[0] * lightW[0] + lightW[1] * lightW[1] + lightW[2] * lightW[2])
            val lvx = (lightW[0] * cam.rx + lightW[2] * cam.rz) / ll
            val lvy = -(lightW[0] * cam.ux + lightW[1] * cam.uy + lightW[2] * cam.uz) / ll
            val tilt = (0.12f + 0.88f * abs(cam.fy)).coerceIn(0.12f, 0.8f)
            for (np in projectNodes(cam, ph)) {
                val n0 = np.n
                val spw = spawn[n0.key] ?: (if (n0.done) 1f else 0f)
                val fog = (1.2f - np.vz / 3300f).coerceIn(0.12f, 1f)
                val c = Offset(np.sx, np.sy)
                val kpx = np.k
                // нить от ленты к планете
                if (cam.project(pathX(n0.wy), pathY(n0.wy), n0.wy, out)) {
                    drawLine(accent.copy(alpha = 0.22f * fog), Offset(out[0], out[1]), Offset(c.x, c.y + np.rw * kpx * 0.9f), strokeWidth = 1f * density)
                }
                if (spw < 0.98f) drawBeacon(c, np.rw * kpx, n0.kind, p.planetTodo ?: p.accent, ph, (1f - spw) * fog, n0.pos)
                if (spw > 0.02f) {
                    val r = np.rw * kpx * spw
                    val glow = p.planetDone ?: lerp(np.spec.c3, np.spec.c1, 0.4f)
                    drawPlanet(c, r, np.spec, ph, glow.copy(alpha = fog), lvx, lvy, tilt)
                }
                val b = burst[n0.key] ?: 0f
                if (b > 0f && b < 1f) {
                    val glow = p.planetDone ?: np.spec.c3
                    drawCircle(glow.copy(alpha = (1f - b) * 0.7f), radius = np.rw * kpx * (1.2f + 3f * b), center = c, style = Stroke(2.2f * density))
                    for (kx in 0 until 8) {
                        val ang = (kx * 45f + 10f) * PI.toFloat() / 180f
                        val dd = np.rw * kpx * (1.6f + 2.6f * b)
                        drawStar(Offset(c.x + cos(ang) * dd, c.y + sin(ang) * dd), 4.5f * density * (1f - 0.5f * b), 1f - b, glow)
                    }
                }
                if (selected == n0.key) drawCircle(p.ink.copy(alpha = 0.85f), radius = np.rw * kpx * 1.6f, center = c, style = Stroke(1.4f * density))
            }
        }

        // подписи ближайших задач и дней
        for (n0 in labelNodes) {
            key(n0.key) {
                val tmp = remember { FloatArray(4) }
                Box(
                    Modifier
                        .offset {
                            val c = camS
                            val sp = specOf(n0)
                            val rw = if (n0.done) 15f + sp.radius * 55f else 11f
                            if (c.project(pathX(n0.wy), pathY(n0.wy) + rw * 1.3f + 8f, n0.wy, tmp)) {
                                IntOffset((tmp[0] - 60f * density).roundToInt(), (tmp[1] + rw * tmp[3] * 1.35f).roundToInt())
                            } else IntOffset(-9000, -9000)
                        }
                        .graphicsLayer { alpha = ((2000f - tmp[2]) / 900f).coerceIn(0f, 1f) }
                        .width(120.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Text(
                        n0.habit.title, color = if (n0.done) p.muted else p.ink, fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp,
                        textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(CircleShape).background(p.bgTop.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
        for (d in visibleDays) {
            key(d.date.toEpochDay()) {
                val tmp = remember { FloatArray(4) }
                val isToday = d.offset == 0
                Box(
                    Modifier
                        .offset {
                            val c = camS
                            if (c.project(pathX(d.startY), pathY(d.startY) + 130f, d.startY, tmp)) IntOffset((tmp[0] - 80f * density).roundToInt(), (tmp[1] - 12f * density).roundToInt())
                            else IntOffset(-9000, -9000)
                        }
                        .graphicsLayer { alpha = ((2600f - tmp[2]) / 1000f).coerceIn(0f, 1f) * (if (tmp[2] < 130f) 0f else 1f) }
                        .width(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        dayLabel(d.date, today), color = if (isToday) p.accentInk else p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(CircleShape)
                            .background(if (isToday) p.accent else p.bgTop.copy(alpha = 0.6f))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // верхняя панель: где сейчас камера
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = 6.dp).clip(CircleShape)
                .background(p.panel2.copy(alpha = 0.75f)).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StarGlyph(14.dp, p.accent)
            Text(chipText, color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
        }
        IconButton(
            onClick = { dist = 560f; focusOnToday(true) },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 12.dp)
        ) { Icon(Icons.Default.MyLocation, "К сегодняшнему дню", tint = p.accent) }

        if (snap.habits.isEmpty()) {
            Column(Modifier.align(Alignment.Center).padding(horizontal = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Пока пусто", color = p.ink, fontSize = 20.sp, fontFamily = p.font)
                Text("Добавь привычки или выбери готовые из шаблонов. За каждую выполненную задачу здесь появится планета.", color = p.muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                Button(
                    onClick = a.openTemplates, modifier = Modifier.padding(top = 14.dp), shape = p.shape(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.accentInk)
                ) { Text("Выбрать из шаблонов") }
            }
        }

        // карточка выбранной задачи выезжает снизу
        AnimatedVisibility(
            visible = selNode != null, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 350f)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            val cur = shown.value
            if (cur != null) {
                val time = snap.reminderMinutes(cur.habit, cur.day)
                Panel(p, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), pad = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HabitAvatar(cur.habit, p, 42.dp, Modifier.padding(end = 12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cur.habit.title, color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Text(
                                listOfNotNull(dayLabel(cur.day, today), cur.habit.category, time?.let { fmtTime(it) }).joinToString(" · "),
                                color = p.muted, fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth()) {
                        if (cur.kind > 0) {
                            OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f), shape = p.shape(50.dp)) { Text("Эта задача ещё впереди", color = p.muted) }
                        } else {
                            Button(
                                onClick = { a.setStatus(cur.habit, cur.day, if (cur.done) 0 else 1) }, modifier = Modifier.weight(1f), shape = p.shape(50.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = p.accentInk)
                            ) {
                                if (cur.done) Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                                Text(if (cur.done) "  Снять отметку" else "Отметить")
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { a.open(cur.habit.id) }, shape = p.shape(50.dp)) { Text("Открыть", color = p.ink) }
                    }
                }
            }
        }
    }
}
