package app.portfoliotree

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.hypot
import kotlin.random.Random

/** The tree lives in a virtual 400 x 520 space; Geo describes where branches and fruit sit in it. */
object Geo {
    fun branch(i: Int): FloatArray {
        val sd = if (i % 2 == 1) 1f else -1f
        val lv = i / 2
        val y = 420f - lv * 58f
        return floatArrayOf(200f, y, 200f + sd * 62f, y - 12f, 200f + sd * (135f - lv * 14f), y - 88f)
    }

    fun pt(b: FloatArray, t: Float): Offset {
        val u = 1f - t
        return Offset(
            u * u * b[0] + 2f * u * t * b[2] + t * t * b[4],
            u * u * b[1] + 2f * u * t * b[3] + t * t * b[5]
        )
    }

    private val FRUIT_T = floatArrayOf(.5f, .66f, .82f, .58f, .74f)

    fun fruitPos(b: FloatArray, k: Int): Offset {
        val p = pt(b, FRUIT_T[k % 5])
        return Offset(p.x + (if (k % 2 == 1) 14f else -14f), p.y + 18f)
    }

    fun fruitRadius(f: Fruit): Float = 4f + 9f * Logic.fruitProgress(f)
}

sealed interface Hit {
    data class FruitHit(val id: String) : Hit
    data class BranchHit(val symbol: String) : Hit
}

fun hitTest(s: AppState, x: Float, y: Float, w: Float, h: Float, lift: Float = 0f): Hit? {
    val sc = minOf(w / TREE_VIEW_W, h * (1f - lift) / 520f)
    val ox = (w - 400f * sc) / 2f
    val oy = h * (1f - lift) - 520f * sc
    val ts = Logic.treeScale(s)
    val vx = (x - ox) / sc
    val vy = (y - oy) / sc
    val tx = 200f + (vx - 200f) / ts
    val ty = 505f + (vy - 505f) / ts
    val tol = maxOf(26f, 14f / ts)

    var bestFruit: String? = null
    var bestD = Float.MAX_VALUE
    s.holdings.forEachIndexed { i, hd ->
        val b = Geo.branch(i)
        Logic.fruits(s, hd).forEachIndexed { k, f ->
            val p = Geo.fruitPos(b, k)
            val d = hypot(p.x - tx, p.y - ty)
            if (d < tol && d < bestD) {
                bestD = d
                bestFruit = f.id
            }
        }
    }
    if (bestFruit != null) return Hit.FruitHit(bestFruit!!)

    var bestBranch: String? = null
    var bd = Float.MAX_VALUE
    s.holdings.forEachIndexed { i, hd ->
        val b = Geo.branch(i)
        for (n in 0..16) {
            val p = Geo.pt(b, n / 16f)
            val d = hypot(p.x - tx, p.y - ty)
            if (d < maxOf(22f, tol - 4f) && d < bd) {
                bd = d
                bestBranch = hd.symbol
            }
        }
    }
    return bestBranch?.let { Hit.BranchHit(it) }
}

fun DrawScope.drawSky(m: Int, fast: Float, slow: Float, lift: Float = 0f) {
    val w = size.width
    val h = size.height
    val mood = MOODS[m]
    drawRect(Brush.verticalGradient(listOf(mood.top, mood.bottom)))
    val u = (w / 400f).coerceAtLeast(1f)

    if (m <= 2) {
        val glow = 1f + 0.12f * kotlin.math.sin(slow * 60f)
        val r = (if (m == 2) 26f else 36f) * u * 1.15f
        val c = Offset(w * 0.82f, h * 0.14f)
        drawCircle(Color(0x28FFD84D), r * 2.3f * glow, c)
        drawCircle(Color(0x40FFD84D), r * 1.6f * glow, c)
        if (m <= 1) {
            for (k in 0 until 14) {
                rotate(slow * 360f + k * (360f / 14f), c) {
                    drawLine(Color(0x66FFE27A), Offset(c.x, c.y - r * 1.35f), Offset(c.x, c.y - r * (if (k % 2 == 0) 1.95f else 1.7f)), r * 0.09f, StrokeCap.Round)
                }
            }
        }
        drawCircle(Color(0xFFFFD84D), r, c)
        drawCircle(Color(0xFFFFF0A8), r * 0.62f, Offset(c.x - r * 0.12f, c.y - r * 0.12f))
    }
    if (m == 0) {
        val cx = w * 0.3f
        val cols = listOf(Color(0x73FF7A7A), Color(0x73FFD84D), Color(0x736EC6FF))
        cols.forEachIndexed { i, col ->
            val rad = w * (0.42f - i * 0.03f)
            drawArc(
                col, 180f, 180f, false,
                Offset(cx - rad, h * 0.55f - rad), Size(rad * 2f, rad * 2f),
                style = Stroke(width = 9f)
            )
        }
    }

    drawLandscape(m, lift)

    val nc = intArrayOf(1, 2, 3, 4, 4, 5, 6)[m]
    val shade = when (m) {
        3 -> Color(0xFFB8C0C6)
        4 -> Color(0xFF99A3AB)
        5 -> Color(0xFF7A8590)
        6 -> Color(0xFF4A5362)
        else -> Color.White
    }
    for (i in 0 until nc) {
        val x = ((slow * (3f + i * 0.4f) + i * 0.23f) % 1f) * (w + 300f * u) - 150f * u
        val y = h * (0.04f + 0.2f * (((i * 37) % 100) / 100f))
        val k = (0.8f + (i % 3) * 0.25f) * u * 1.35f
        drawOval(shade, Offset(x - 38f * k, y - 14f * k), Size(76f * k, 28f * k))
        drawOval(shade, Offset(x - 40f * k, y - 22f * k), Size(44f * k, 28f * k))
        drawOval(shade, Offset(x - 12f * k, y - 28f * k), Size(52f * k, 32f * k))
    }

    val n = intArrayOf(0, 0, 0, 0, 26, 44, 64)[m]
    if (n > 0) {
        val wind = intArrayOf(0, 0, 0, 0, -14, -70, -110)[m] * 0.08f
        val rnd = Random(5 + m)
        for (i in 0 until n) {
            val rx = rnd.nextFloat()
            val ry = rnd.nextFloat()
            val x = rx * w
            val y = ((fast + ry) % 1f) * h
            drawLine(Color(0xB3D7E9F7), Offset(x, y), Offset(x + wind, y + 18f), strokeWidth = 3f)
        }
    }
    if (m == 6) {
        val ph = (slow * 18f) % 1f
        if (ph < 0.05f) drawRect(Color(0x99FFFFFF))
    }
}

fun DrawScope.drawTree(s: AppState, pulse: Float, swayDeg: Float, water: Float = 0f, lift: Float = 0f, t: Float = -1f) {
    val w = size.width
    val h = size.height
    val sc = minOf(w / TREE_VIEW_W, h * (1f - lift) / 520f)
    val ox = (w - 400f * sc) / 2f
    val oy = h * (1f - lift) - 520f * sc
    val ts = Logic.treeScale(s)
    val dd = Logic.drawdown(s).toFloat()
    val total = Logic.total(s).coerceAtLeast(1.0)
    val bloom = Logic.reachedGoal(s)
    val pivot = Offset(200f, 505f)

    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 15f; style = Paint.Style.STROKE
        strokeWidth = 4f; color = 0xFF1B4D24.toInt(); isFakeBoldText = true
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; textSize = 15f; color = 0xFFFFFFFF.toInt(); isFakeBoldText = true
    }

    withTransform({
        translate(ox, oy)
        scale(sc, sc, Offset.Zero)
    }) {
        drawOval(Color(0x30143014), Offset(60f, 498f), Size(280f, 22f))
        withTransform({
            scale(ts, ts, pivot)
            rotate(swayDeg, pivot)
        }) {
            drawTrunk()
            val hue0 = foliageHue(dd)
            val aliveAll = (1f - dd * 1.6f).coerceIn(0f, 1f)
            if (s.holdings.isNotEmpty()) {
                val crown = listOf(
                    Triple(200f, 238f, 30f), Triple(174f, 252f, 24f), Triple(226f, 252f, 24f),
                    Triple(184f, 218f, 22f), Triple(216f, 218f, 22f), Triple(200f, 200f, 18f)
                )
                drawFoliage(crown.take(1 + Math.round((crown.size - 1) * aliveAll)), hue0)
            }

            s.holdings.forEachIndexed { i, hd ->
                val b = Geo.branch(i)
                val share = (Logic.value(s, hd) / total).toFloat()
                drawTaperedBranch(b, maxOf(7f, 8f + share * 16f))
                val br = Random(31 + i * 17)
                val nb = 6 + Math.round(share * 8f)
                val blobs = ArrayList<Triple<Float, Float, Float>>()
                for (q in 0 until nb) {
                    if (q.toFloat() / nb >= 1f - dd * 1.6f) continue
                    val p = Geo.pt(b, (.42f + .58f * q / nb).coerceAtMost(1f))
                    val rad = (11f + share * 16f) * (.8f + .4f * br.nextFloat())
                    blobs.add(Triple(p.x + (br.nextFloat() - .5f) * 14f, p.y - 4f + (br.nextFloat() - .5f) * 12f, rad))
                }
                drawFoliage(blobs, foliageHue(dd))

                val r = Random(77 + i * 131)
                val n = 8 + Math.round(share * 14f)
                for (j in 0 until n) {
                    val p = Geo.pt(b, .3f + .72f * r.nextFloat())
                    val x = p.x + (r.nextFloat() - .5f) * 56f
                    val y = p.y + (r.nextFloat() - .5f) * 44f
                    val a = r.nextFloat() * 180f
                    val hu = (125f - dd * 380f * (r.nextFloat() + .4f)).coerceIn(38f, 130f)
                    val li = .34f + r.nextFloat() * .14f
                    if (j.toFloat() / n < 1f - dd * 1.6f) {
                        rotate(a, Offset(x, y)) {
                            drawOval(Color.hsl(hu, .55f, li), Offset(x - 9f, y - 5f), Size(18f, 10f))
                        }
                        if (bloom && j % 4 == 0) drawCircle(Color(0xFFFFC2DD), 4f, Offset(x + 4f, y - 3f))
                    }
                }

                for (k in 0 until minOf(hd.sprouts, 6)) {
                    val p = Geo.pt(b, .25f + .07f * k)
                    val dx = if (k % 2 == 1) 14f else -14f
                    drawLine(Color(0xFF7A5230), p, Offset(p.x + dx, p.y - 16f), strokeWidth = 3f)
                    drawOval(Color(0xFF7FD66A), Offset(p.x + dx - 8f, p.y - 21f), Size(16f, 10f))
                }

                val dc = s.divs[hd.symbol]
                if (dc != null && dc.events.isEmpty()) {
                    listOf(.5f, .7f, .86f).forEachIndexed { k, t ->
                        val p = Geo.pt(b, t)
                        drawCircle(Color(0xFFFFD1E6), 5f, Offset(p.x + (if (k % 2 == 1) 10f else -10f), p.y + 12f))
                    }
                }

                Logic.fruits(s, hd).forEachIndexed { k, f ->
                    val pos = Geo.fruitPos(b, k)
                    val p = Geo.pt(b, listOf(.5f, .66f, .82f, .58f, .74f)[k])
                    val g = Logic.fruitProgress(f)
                    val rad = Geo.fruitRadius(f) * (if (f.ripe) pulse else 1f)
                    drawLine(Color(0xFF6B4A2B), p, Offset(pos.x, pos.y - rad), strokeWidth = 2f)
                    val col = if (f.ripe) Color(0xFFFF8A1F) else Color.hsl(110f - 70f * g, .65f, .48f)
                    drawCircle(col, rad, pos)
                    drawCircle(Color(0x88FFFFFF), rad * .25f, Offset(pos.x - rad * .3f, pos.y - rad * .3f))
                }

                drawContext.canvas.nativeCanvas.drawText(hd.symbol, b[4], b[5] - 34f, outline)
                drawContext.canvas.nativeCanvas.drawText(hd.symbol, b[4], b[5] - 34f, fill)
            }
            drawCritters(s, if (t < 0f) -1f else t * 60f)
        }
    }

    if (water > 0f && water < 1f) {
        for (i in 0 until 18) {
            val p = (water * 1.3f - i * 0.03f).coerceIn(0f, 1f)
            val x = w * (0.35f + 0.3f * (((i * 37) % 100) / 100f))
            val y = h * 0.12f + p * h * 0.5f
            drawCircle(Color(0xFF4FA3FF).copy(alpha = 1f - p), 7f, Offset(x, y))
        }
    }
}

/** Renders the home-screen widget picture: sky, tree and a small text summary. */
fun renderWidgetBitmap(s: AppState, w: Int, h: Int): Bitmap {
    val img = ImageBitmap(w, h)
    val canvas = Canvas(img)
    val ds = CanvasDrawScope()
    val (chg, pct) = Logic.dayChange(s)
    val m = Logic.mood(pct)
    ds.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
        val clip = Path().apply {
            addRoundRect(RoundRect(0f, 0f, w.toFloat(), h.toFloat(), 56f, 56f))
        }
        clipPath(clip) {
            drawSky(m, 0.3f, 0.3f)
            drawTree(s, 1f, 0f)
        }
    }
    val bmp = img.asAndroidBitmap()
    val nc = android.graphics.Canvas(bmp)
    val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    nc.drawRoundRect(24f, 24f, w - 24f, 24f + h * 0.30f, 32f, 32f, bar)
    val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); isFakeBoldText = true }
    t.textSize = h * 0.095f
    nc.drawText(usd(Logic.total(s)), 48f, 24f + h * 0.095f + 10f, t)
    t.textSize = h * 0.058f
    t.isFakeBoldText = false
    val sign = if (pct >= 0) "▲ +" else "▼ −"
    nc.drawText(MOODS[m].emoji + " " + sign + String.format(java.util.Locale.US, "%.2f%%", Math.abs(pct)), 48f, 24f + h * 0.17f + 10f, t)
    val ripe = Logic.ripeCount(s)
    nc.drawText(if (ripe > 0) "🍊 ผลสุกพร้อมเก็บ $ripe ลูก" else "ยังไม่มีผลสุก", 48f, 24f + h * 0.245f + 10f, t)
    return bmp
}
