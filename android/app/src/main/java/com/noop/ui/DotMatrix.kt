package com.noop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// MARK: - DotMatrix — the "Matrix" theme's data drawing
//
// Every filled data shape (bar, area under a line, capsule tube, stage segment) is drawn as a grid of
// round dots on ONE global pitch, so neighbouring shapes line up dot-for-dot. Areas fade toward their
// base; scores render as particle spheres. Pure DrawScope helpers: no state, no composables.

internal object DotMatrix {
    /** Grid pitch (centre-to-centre) for dot fields. */
    fun DrawScope.pitch(): Float = 5.5.dp.toPx()

    /** Dot radius for dot fields. */
    fun DrawScope.dotRadius(): Float = 1.35.dp.toPx()

    /** Grid centres inside [lo, hi] on the global pitch. */
    private fun gridCentres(lo: Float, hi: Float, pitch: Float): FloatArray {
        val first = ceil((lo - pitch / 2f) / pitch).toInt()
        val last = floor((hi - pitch / 2f) / pitch).toInt()
        if (last < first) return FloatArray(0)
        return FloatArray(last - first + 1) { (first + it) * pitch + pitch / 2f }
    }

    /**
     * Fill the rectangle [left]..[right] × [top]..[bottom] with dots of [color]. When [fadeTo] is set, each
     * row's alpha falls linearly from the colour's alpha at [top] to `alpha * fadeTo` at [bottom]. A
     * rectangle narrower than one pitch still gets one column, so thin bars stay visible.
     */
    fun DrawScope.dotRect(
        left: Float, top: Float, right: Float, bottom: Float,
        color: Color, fadeTo: Float? = 0.28f,
    ) {
        if (right <= left || bottom <= top) return
        val p = pitch()
        val r = dotRadius()
        var xs = gridCentres(left, right, p)
        if (xs.isEmpty()) xs = floatArrayOf((left + right) / 2f)
        var ys = gridCentres(top, bottom, p)
        if (ys.isEmpty()) ys = floatArrayOf((top + bottom) / 2f)
        val span = (bottom - top).coerceAtLeast(1f)
        for (y in ys) {
            val a = if (fadeTo == null) color.alpha else color.alpha * (1f - (1f - fadeTo) * ((y - top) / span))
            val pts = ArrayList<Offset>(xs.size)
            for (x in xs) pts.add(Offset(x, y))
            drawPoints(pts, PointMode.Points, color.copy(alpha = a.coerceIn(0f, 1f)), strokeWidth = r * 2f, cap = StrokeCap.Round)
        }
    }

    /**
     * A dot field under a polyline: one dot column per grid x, from the line down to [baseY], fading toward
     * the base. [pts] must be sorted by x.
     */
    fun DrawScope.dotArea(
        pts: List<Offset>, baseY: Float, color: Color, fadeTo: Float = 0.12f,
        revealX: Float = Float.POSITIVE_INFINITY,
    ) {
        if (pts.size < 2) return
        val p = pitch()
        val r = dotRadius()
        val xs = gridCentres(pts.first().x, pts.last().x, p).filter { it <= revealX }
        val top = pts.minOf { it.y }
        val span = (baseY - top).coerceAtLeast(1f)
        // Bucket by row so each alpha level is one drawPoints call.
        val rows = HashMap<Int, ArrayList<Offset>>()
        var seg = 0
        for (x in xs) {
            while (seg < pts.size - 2 && pts[seg + 1].x < x) seg++
            val a = pts[seg]; val b = pts[seg + 1]
            val t = if (b.x > a.x) ((x - a.x) / (b.x - a.x)).coerceIn(0f, 1f) else 0f
            val yLine = a.y + (b.y - a.y) * t
            for (y in gridCentres(yLine, baseY, p)) {
                rows.getOrPut(floor(y / p).toInt()) { ArrayList() }.add(Offset(x, y))
            }
        }
        for ((row, list) in rows) {
            val y = row * p + p / 2f
            val a = color.alpha * (1f - (1f - fadeTo) * ((y - top) / span).coerceIn(0f, 1f))
            drawPoints(list, PointMode.Points, color.copy(alpha = a), strokeWidth = r * 2f, cap = StrokeCap.Round)
        }
    }

    /** A dotted trace along a polyline: dots every [step] px of path length. */
    fun DrawScope.dotTrace(
        pts: List<Offset>, color: Color, step: Float = 4.5.dp.toPx(), radius: Float = 1.7.dp.toPx(),
        revealX: Float = Float.POSITIVE_INFINITY,
    ) {
        if (pts.isEmpty()) return
        val out = ArrayList<Offset>()
        out.add(pts.first())
        var carry = 0f
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            val dx = b.x - a.x; val dy = b.y - a.y
            val len = sqrt(dx * dx + dy * dy)
            if (len <= 0f) continue
            var d = step - carry
            while (d <= len) {
                out.add(Offset(a.x + dx * d / len, a.y + dy * d / len))
                d += step
            }
            carry = len - (d - step)
        }
        val shown = if (revealX == Float.POSITIVE_INFINITY) out else out.filter { it.x <= revealX }
        drawPoints(shown, PointMode.Points, color, strokeWidth = radius * 2f, cap = StrokeCap.Round)
    }

    /**
     * A particle sphere: a cloud of dots inside a circle, denser toward the rim, centred in the scope.
     * [fill] (0..1) sets how many particles light up; [now] (seconds) gives each a slow twinkle.
     * Deterministic per size, so a static render never shimmers between recompositions.
     */
    fun DrawScope.particleSphere(fill: Double, color: Color, now: Double = 0.0) {
        val radius = min(size.width, size.height) / 2f - 1f
        if (radius <= 2f) return
        val cx = size.width / 2f
        val cy = size.height / 2f
        val count = (radius * radius / 11f).toInt().coerceIn(45, 520)
        val lit = (count * (0.30 + 0.70 * fill.coerceIn(0.0, 1.0))).toInt()
        val dim = ArrayList<Offset>()
        val buckets = Array(4) { ArrayList<Offset>() }
        var s = 0x9E3779B9.toInt() xor (radius.toInt() * 7919)
        fun next(): Float { s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); return ((s ushr 1) % 100000) / 100000f }
        for (i in 0 until count) {
            // Each particle orbits slowly at its own speed and direction and the cloud breathes a
            // little, driven by [now]; at now = 0 (static renders, reduced motion) nothing moves.
            val speed = (0.04f + next() * 0.10f) * (if (i % 2 == 0) 1f else -1f)
            val a = next() * 2f * PI.toFloat() + (now * speed).toFloat()
            val breathe = if (now == 0.0) 1f else (1.0 + 0.018 * sin(now * 0.9 + i * 0.37)).toFloat()
            val d = (radius * next().toDouble().pow(0.32).toFloat() * breathe).coerceAtMost(radius)
            val o = Offset(cx + cos(a) * d, cy + sin(a) * d)
            if (i >= lit) { dim.add(o); continue }
            val base = next()
            val tw = if (now == 0.0) base else ((sin(now * 1.3 + i * 0.7) + 1.0) / 2.0 * 0.5 + base * 0.5).toFloat()
            buckets[(tw * 3.999f).toInt().coerceIn(0, 3)].add(o)
        }
        val r = max(1.1f, radius / 46f)
        drawPoints(dim, PointMode.Points, color.copy(alpha = 0.10f), strokeWidth = r * 2f, cap = StrokeCap.Round)
        val alphas = floatArrayOf(0.30f, 0.50f, 0.72f, 0.95f)
        for (k in 0 until 4) {
            drawPoints(buckets[k], PointMode.Points, color.copy(alpha = alphas[k]), strokeWidth = r * 2f, cap = StrokeCap.Round)
        }
    }

    /** Boop: the Aurora logo colours, top to bottom (Charge green, cyan, Rest purple), as in the launcher icon. */
    val AURORA: List<Color> = listOf(Color(0xFF7CD3A0), Color(0xFF6CC3E0), Color(0xFFB08CF0))

    /**
     * [particleSphere] with each particle coloured by its height, blending through [colors] from top to
     * bottom (the Aurora logo). Same particles, motion and brightness steps; the dim (unlit) particles
     * take their own height's colour too.
     */
    fun DrawScope.particleSphereGradient(fill: Double, colors: List<Color> = AURORA, now: Double = 0.0) {
        val radius = min(size.width, size.height) / 2f - 1f
        if (radius <= 2f || colors.isEmpty()) return
        val cx = size.width / 2f
        val cy = size.height / 2f
        val count = (radius * radius / 11f).toInt().coerceIn(45, 520)
        val lit = (count * (0.30 + 0.70 * fill.coerceIn(0.0, 1.0))).toInt()
        val bands = 8
        val dim = Array(bands) { ArrayList<Offset>() }
        val buckets = Array(4) { Array(bands) { ArrayList<Offset>() } }
        var s = 0x9E3779B9.toInt() xor (radius.toInt() * 7919)
        fun next(): Float { s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); return ((s ushr 1) % 100000) / 100000f }
        for (i in 0 until count) {
            val speed = (0.04f + next() * 0.10f) * (if (i % 2 == 0) 1f else -1f)
            val a = next() * 2f * PI.toFloat() + (now * speed).toFloat()
            val breathe = if (now == 0.0) 1f else (1.0 + 0.018 * sin(now * 0.9 + i * 0.37)).toFloat()
            val d = (radius * next().toDouble().pow(0.32).toFloat() * breathe).coerceAtMost(radius)
            val o = Offset(cx + cos(a) * d, cy + sin(a) * d)
            val band = (((o.y - (cy - radius)) / (2f * radius)) * bands).toInt().coerceIn(0, bands - 1)
            if (i >= lit) { dim[band].add(o); continue }
            val base = next()
            val tw = if (now == 0.0) base else ((sin(now * 1.3 + i * 0.7) + 1.0) / 2.0 * 0.5 + base * 0.5).toFloat()
            buckets[(tw * 3.999f).toInt().coerceIn(0, 3)][band].add(o)
        }
        fun bandColor(b: Int): Color {
            if (colors.size == 1) return colors[0]
            val t = (b + 0.5f) / bands * (colors.size - 1)
            val k = t.toInt().coerceAtMost(colors.size - 2)
            return androidx.compose.ui.graphics.lerp(colors[k], colors[k + 1], t - k)
        }
        val r = max(1.1f, radius / 46f)
        val alphas = floatArrayOf(0.30f, 0.50f, 0.72f, 0.95f)
        for (b in 0 until bands) {
            val c = bandColor(b)
            drawPoints(dim[b], PointMode.Points, c.copy(alpha = 0.10f), strokeWidth = r * 2f, cap = StrokeCap.Round)
            for (k in 0 until 4) {
                drawPoints(buckets[k][b], PointMode.Points, c.copy(alpha = alphas[k]), strokeWidth = r * 2f, cap = StrokeCap.Round)
            }
        }
    }

    /** A horizontal dotted band filled to [frac], with the remainder as dim dots. */
    fun DrawScope.dotBand(frac: Double, color: Color, track: Color) {
        val f = frac.coerceIn(0.0, 1.0).toFloat()
        dotRect(0f, 0f, size.width, size.height, track, fadeTo = null)
        if (f > 0f) dotRect(0f, 0f, size.width * f, size.height, color, fadeTo = null)
    }
    /**
     * A small run of days (e.g. a 7-day history beside a row value) as a mini dotted LINE over a faint
     * dot field, scaled to the run's own min..max. Missing (NaN) days are skipped, so the line joins the
     * days that have a value; fewer than two leaves a faint baseline. [reveal] draws it in left to right.
     */
    fun DrawScope.miniBars(values: List<Double>, color: Color, track: Color, reveal: Float = 1f) {
        if (values.isEmpty()) return
        val pad = 3.dp.toPx()
        val slot = (size.width - 2 * pad) / (values.size - 1).coerceAtLeast(1)
        val finite = values.filter { it.isFinite() }
        if (finite.size < 2) {
            dotRect(0f, size.height - pitch(), size.width, size.height, track, fadeTo = null)
            return
        }
        val lo = finite.min(); val hi = finite.max()
        val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
        val pts = values.mapIndexedNotNull { i, v ->
            if (!v.isFinite()) null
            else Offset(pad + i * slot, pad + (1f - ((v - lo) / span).toFloat()) * (size.height - 2 * pad))
        }
        val revealX = reveal * size.width
        dotArea(pts, size.height, color.copy(alpha = color.alpha * 0.55f), fadeTo = 0.10f, revealX = revealX)
        dotTrace(pts, color, step = 3.6.dp.toPx(), radius = 1.4.dp.toPx(), revealX = revealX)
        val last = pts.last()
        if (last.x <= revealX + 1f) drawCircle(color, radius = 2.4.dp.toPx(), center = last)
    }
    /** Column [i] of [n]'s share of an overall [reveal] (0..1): columns rise one after another, overlapping. */
    fun staggered(reveal: Float, i: Int, n: Int): Float {
        if (reveal >= 1f) return 1f
        val span = 0.45f
        val start = if (n <= 1) 0f else (i.toFloat() / (n - 1)) * (1f - span)
        val t = ((reveal - start) / span).coerceIn(0f, 1f)
        return 1f - (1f - t) * (1f - t)
    }
}

/**
 * A slow clock (seconds) for living dot visuals: particle spheres drift and twinkle off it. Ticks at
 * ~30 fps only while the caller is on screen, and stays at 0 (fully static) when the system's
 * reduce-motion / animator-scale setting asks for no animation.
 */
@Composable
internal fun rememberDotClock(): State<Double> {
    val reduce = rememberReduceMotion()
    // Battery saver (and screenshot posing) holds every living visual still: no frame loop at all.
    val still = rememberPoseStill()
    val t = remember { mutableDoubleStateOf(0.0) }
    if (!reduce && !still) {
        LaunchedEffect(Unit) {
            val start = withFrameNanos { it }
            var last = 0L
            while (true) {
                withFrameNanos { n ->
                    if (n - last >= 33_000_000L) {
                        t.doubleValue = (n - start) / 1e9 + 0.001
                        last = n
                    }
                }
            }
        }
    }
    return t
}

/**
 * A one-shot 0 → 1 reveal for dot charts, restarted whenever [key] (the data) changes: traces and areas
 * draw in left to right, bars rise in a stagger. Instantly 1 under reduce-motion.
 */
@Composable
internal fun rememberDotReveal(key: Any?): State<Float> {
    val reduce = rememberReduceMotion()
    val anim = remember(key) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key, reduce) {
        if (!reduce) anim.animateTo(1f, tween(durationMillis = 800, easing = FastOutSlowInEasing))
    }
    return anim.asState()
}
