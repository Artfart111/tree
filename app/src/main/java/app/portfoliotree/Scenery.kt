package app.portfoliotree

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Mountains, hills and a flower meadow, tinted by the weather mood (m: 0 = brightest, 6 = storm). */
fun DrawScope.drawLandscape(m: Int, lift: Float) {
    val w = size.width
    val h = size.height
    val bottom = h * (1f - lift)
    val sc = minOf(w / TREE_VIEW_W, bottom / 520f)
    val top = bottom - 40f * sc
    val dark = floatArrayOf(0f, 0f, 0.08f, 0.22f, 0.36f, 0.5f, 0.62f)[m]
    val haze = MOODS[m].bottom
    val storm = Color(0xFF38424E)
    fun tint(c: Color, mist: Float = 0f): Color = lerp(lerp(c, haze, mist), storm, dark)

    // far mountains
    val far = listOf(0f to .10f, .10f to .30f, .22f to .17f, .38f to .43f, .52f to .20f, .68f to .36f, .84f to .19f, 1f to .30f)
    val fb = top - 0.03f * w
    val farPts = far.map { Offset(it.first * w, fb - it.second * w) }
    val farPath = Path().apply {
        moveTo(0f, top); farPts.forEach { lineTo(it.x, it.y) }; lineTo(w, top); close()
    }
    drawPath(farPath, tint(Color(0xFF8FA6C7), 0.35f))
    // snow caps and shaded sides on the tall peaks
    for (i in 1 until farPts.size - 1) {
        val p = farPts[i]
        if (far[i].second < 0.29f) continue
        val l = farPts[i - 1]
        val r = farPts[i + 1]
        val cl = Offset(p.x + (l.x - p.x) * 0.22f, p.y + (l.y - p.y) * 0.22f)
        val cr = Offset(p.x + (r.x - p.x) * 0.22f, p.y + (r.y - p.y) * 0.22f)
        val cap = Path().apply {
            moveTo(p.x, p.y); lineTo(cl.x, cl.y)
            lineTo(cl.x + (p.x - cl.x) * 0.35f, cl.y + 0.022f * w)
            lineTo(p.x, p.y + 0.05f * w)
            lineTo(cr.x - (cr.x - p.x) * 0.35f, cr.y + 0.022f * w)
            lineTo(cr.x, cr.y); close()
        }
        drawPath(cap, tint(Color(0xFFF4F8FC), 0.1f))
        val shade = Path().apply {
            moveTo(p.x, p.y); lineTo(r.x, r.y); lineTo(p.x + (r.x - p.x) * 0.5f, fb + 0.02f * w); lineTo(p.x, fb + 0.02f * w); close()
        }
        drawPath(shade, Color(0x1A1B2A44))
    }

    // mid hills with tiny pines
    fun hillY(x: Float, base: Float, amp: Float, ph: Float, fr: Float) = base - amp * (0.5f + 0.5f * sin(x / w * fr * 2f * PI.toFloat() + ph))
    val midBase = top - 0.045f * w
    val mid = Path().apply {
        moveTo(0f, h)
        var x = 0f
        while (x <= w + 1f) { lineTo(x, hillY(x, midBase, 0.07f * w, 0.6f, 1.3f)); x += w / 28f }
        lineTo(w, h); close()
    }
    drawPath(mid, tint(Color(0xFF6FAF86), 0.15f))
    listOf(.04f, .09f, .15f, .83f, .9f, .96f).forEachIndexed { i, fx ->
        val x = fx * w
        val y = hillY(x, midBase, 0.07f * w, 0.6f, 1.3f) + 0.006f * w
        val sz = (0.035f + 0.012f * (i % 3)) * w
        val pine = tint(Color(0xFF2F6B49))
        drawRect(tint(Color(0xFF5B3A22)), Offset(x - sz * 0.07f, y - sz * 0.2f), Size(sz * 0.14f, sz * 0.25f))
        for (k in 0..2) {
            val yy = y - sz * 0.2f - k * sz * 0.33f
            val ww = sz * (0.55f - k * 0.13f)
            drawPath(Path().apply { moveTo(x, yy - sz * 0.5f); lineTo(x - ww, yy); lineTo(x + ww, yy); close() }, pine)
        }
    }

    // near hills
    val nearBase = top - 0.012f * w
    val near = Path().apply {
        moveTo(0f, h)
        var x = 0f
        while (x <= w + 1f) { lineTo(x, hillY(x, nearBase, 0.045f * w, 2.2f, 1.7f)); x += w / 28f }
        lineTo(w, h); close()
    }
    drawPath(near, Brush.verticalGradient(listOf(tint(Color(0xFF7CC464)), tint(Color(0xFF3F8F46))), startY = top - 0.05f * w, endY = h))

    // meadow flowers and grass tufts
    val rnd = Random(21)
    val u = w / 400f
    val cols = listOf(Color(0xFFFFFFFF), Color(0xFFFFE066), Color(0xFFFF9EC4), Color(0xFFB69CFF))
    for (i in 0 until 46) {
        val x = rnd.nextFloat() * w
        val y = top + 6f * sc + rnd.nextFloat() * (h - top - 6f * sc)
        val c = cols[rnd.nextInt(cols.size)]
        val r = (1.8f + rnd.nextFloat() * 1.8f) * u
        drawLine(tint(Color(0xFF2F7A3A)), Offset(x, y), Offset(x, y + r * 2.4f), r * 0.5f)
        drawCircle(tint(c), r, Offset(x, y))
        drawCircle(tint(Color(0xFFF2B01E)), r * 0.38f, Offset(x, y))
    }
    for (i in 0 until 40) {
        val x = rnd.nextFloat() * w
        val y = top + 4f * sc + rnd.nextFloat() * (h - top)
        val g = tint(Color(0xFF2E7D3C))
        drawLine(g, Offset(x, y), Offset(x - 3f * u, y - 7f * u), 1.6f * u, StrokeCap.Round)
        drawLine(g, Offset(x, y), Offset(x + 3f * u, y - 7f * u), 1.6f * u, StrokeCap.Round)
        drawLine(g, Offset(x, y), Offset(x, y - 9f * u), 1.6f * u, StrokeCap.Round)
    }
}

// ---------------------------------------------------------------- tree parts (tree space)

const val TREE_VIEW_W = 350f

fun DrawScope.drawTrunk(topY: Float = 250f) {
    val trunk = Path().apply {
        moveTo(170f, 514f)
        cubicTo(188f, 470f, 193f, topY + 90f, 190f, topY)
        lineTo(210f, topY)
        cubicTo(207f, topY + 90f, 212f, 470f, 230f, 514f)
        close()
    }
    drawPath(trunk, Brush.horizontalGradient(listOf(Color(0xFF583519), Color(0xFF8E6038), Color(0xFF5A381B)), startX = 170f, endX = 230f))
    val bark = Color(0x33000000)
    drawLine(bark, Offset(195f, 500f), Offset(196f, 400f), 2f, StrokeCap.Round)
    drawLine(bark, Offset(205f, 480f), Offset(204f, 360f), 2f, StrokeCap.Round)
    drawLine(bark, Offset(199f, 340f), Offset(199f, 280f), 2f, StrokeCap.Round)
    drawOval(Color(0x44000000), Offset(196f, 428f), Size(9f, 14f))
    val root = Color(0xFF5A381B)
    drawLine(root, Offset(184f, 500f), Offset(150f, 516f), 9f, StrokeCap.Round)
    drawLine(root, Offset(216f, 500f), Offset(250f, 516f), 9f, StrokeCap.Round)
    drawLine(root, Offset(176f, 508f), Offset(158f, 505f), 6f, StrokeCap.Round)
}

private fun tangent(b: FloatArray, t: Float): Offset {
    val u = 1f - t
    return Offset(2f * u * (b[2] - b[0]) + 2f * t * (b[4] - b[2]), 2f * u * (b[3] - b[1]) + 2f * t * (b[5] - b[3]))
}

/** A branch that narrows toward its tip. */
fun DrawScope.drawTaperedBranch(b: FloatArray, w0: Float) {
    val n = 16
    val left = ArrayList<Offset>()
    val right = ArrayList<Offset>()
    for (k in 0..n) {
        val t = k / n.toFloat()
        val p = Geo.pt(b, t)
        val d = tangent(b, t)
        val len = hypot(d.x, d.y).coerceAtLeast(0.001f)
        val nx = -d.y / len
        val ny = d.x / len
        val wk = (w0 + (w0 * 0.4f - w0) * t) / 2f
        left.add(Offset(p.x + nx * wk, p.y + ny * wk))
        right.add(Offset(p.x - nx * wk, p.y - ny * wk))
    }
    val path = Path().apply {
        moveTo(left[0].x, left[0].y)
        left.forEach { lineTo(it.x, it.y) }
        for (k in n downTo 0) lineTo(right[k].x, right[k].y)
        close()
    }
    drawPath(path, Color(0xFF8A5E38))
    drawPath(path, Color(0x55301A0A), style = Stroke(width = 1.4f))
    // little twigs
    val t1 = Geo.pt(b, 0.62f)
    val t2 = Geo.pt(b, 0.8f)
    drawLine(Color(0xFF7A5230), t1, Offset(t1.x + (b[4] - b[0]) * 0.05f, t1.y - 16f), 2.2f, StrokeCap.Round)
    drawLine(Color(0xFF7A5230), t2, Offset(t2.x - (b[4] - b[0]) * 0.04f, t2.y - 13f), 2f, StrokeCap.Round)
}

/** Soft rounded foliage: dark base, lighter middle, highlight. blobs are (x, y, radius). */
fun DrawScope.drawFoliage(blobs: List<Triple<Float, Float, Float>>, hue: Float, dl: Float = 0f) {
    blobs.forEach { (x, y, r) -> drawCircle(Color.hsl(hue, .52f, (.26f + dl).coerceIn(0f, 1f)), r, Offset(x, y)) }
    blobs.forEach { (x, y, r) -> drawCircle(Color.hsl(hue, .55f, (.36f + dl).coerceIn(0f, 1f)), r * .8f, Offset(x - r * .12f, y - r * .2f)) }
    blobs.forEach { (x, y, r) -> drawCircle(Color.hsl(hue, .6f, (.48f + dl).coerceIn(0f, 1f)).copy(alpha = .8f), r * .42f, Offset(x - r * .3f, y - r * .4f)) }
}

fun foliageHue(dd: Float): Float = (125f - dd * 340f).coerceIn(38f, 128f)
