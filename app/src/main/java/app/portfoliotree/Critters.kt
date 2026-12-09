package app.portfoliotree

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.random.Random

private val BIRD_COLORS = listOf(Color(0xFF3B82C4), Color(0xFFD64545), Color(0xFFE8B832), Color(0xFF6A5ACD))

private fun ease(u: Float): Float { val v = 1f - u.coerceIn(0f, 1f); return 1f - v * v * v }

private val BIRDS_BY_MOOD = intArrayOf(3, 2, 2, 1, 0, 0, 0)
private val LEAF_ACTIVITY = floatArrayOf(0.10f, 0.14f, 0.22f, 0.38f, 0.55f, 0.85f, 1f)
private val LEAF_WIND = floatArrayOf(0f, 0f, 6f, 12f, 25f, 95f, 140f)

/** Branch choice for animals: the better a branch did today, the likelier it is picked; clear losers are avoided. */
private fun pickBranch(pcts: FloatArray, cycle: Int, seed: Int): Int {
    val n = pcts.size
    var cands = (0 until n).filter { pcts[it] >= -1.5f }
    if (cands.isEmpty()) cands = (0 until n).toList()
    val top = cands.sortedByDescending { pcts[it] }.take(maxOf(1, (cands.size + 1) / 2))
    return top[(cycle * 5 + seed) % top.size]
}

/**
 * The wildlife follows the market:
 *  - birds: many on bright days, fewer when cloudy, none in rain, wind or storm; they perch on branches that are doing well
 *  - squirrel: only on calm days; heads for a branch with a ripe dividend fruit, otherwise a branch that is up
 *  - falling leaves: more the worse the mood, taken mostly from branches that are down, blown sideways by wind
 * Drawn in tree space; tSec loops every 60 s.
 */
fun DrawScope.drawCritters(n: Int, tSec: Float, m: Int, pcts: FloatArray, ripe: IntArray, hue: Float) {
    if (n == 0 || tSec < 0f || pcts.size != n) return
    val birds = BIRDS_BY_MOOD[m]
    val gate = if (m == 3) 2 else 1
    if (birds >= 1) bird(n, tSec, 20f, 0f, 3, gate, pcts)
    if (birds >= 2) bird(n, tSec, 30f, 12f, 11, gate, pcts)
    if (birds >= 3) bird(n, tSec, 15f, 5f, 7, gate, pcts)
    if (m <= 3) squirrel(n, tSec, if (m == 3) 2 else 1, pcts, ripe)
    fallingLeaves(n, tSec, m, pcts, hue)
}

private fun DrawScope.fallingLeaves(n: Int, tSec: Float, m: Int, pcts: FloatArray, hue: Float) {
    val act = LEAF_ACTIVITY[m]
    val wind = LEAF_WIND[m]
    val periods = floatArrayOf(4f, 5f, 6f, 10f, 12f)
    val order = (0 until n).sortedBy { pcts[it] }
    val pool = order.take(maxOf(1, (n + 1) / 2))
    for (i in 0 until 16) {
        val p = periods[i % 5]
        val u = (tSec + i * 1.7f) % 60f
        val cyc = (u / p).toInt()
        val local = (u % p) / p
        val r = Random(i * 7919 + cyc * 104729 + 13)
        if (r.nextFloat() > act) continue
        val b = Geo.branch(pool[r.nextInt(pool.size)])
        val p0 = Geo.pt(b, 0.5f + 0.5f * r.nextFloat())
        val phase = r.nextFloat() * 6.28f
        val x = p0.x + sin(local * 7f + phase) * (10f + wind * 0.1f) + wind * local * local
        val y = p0.y + local * (505f - p0.y) * 0.95f
        val a = (minOf(local / 0.08f, (1f - local) / 0.15f)).coerceIn(0f, 1f)
        val spin = local * 360f * (if (r.nextBoolean()) 1f else -1f) * (1f + wind / 60f)
        val col = Color.hsl((hue - 10f - 30f * r.nextFloat()).coerceIn(30f, 130f), .55f, .38f + .1f * r.nextFloat()).copy(alpha = a)
        rotate(spin, Offset(x, y)) { drawOval(col, Offset(x - 5f, y - 2.8f), Size(10f, 5.6f)) }
    }
}

private fun DrawScope.bird(n: Int, tSec: Float, period: Float, offset: Float, seed: Int, gate: Int, pcts: FloatArray) {
    val u = (tSec + offset) % 60f
    val cycle = (u / period).toInt()
    val t = u % period
    if (t > 14f || cycle % gate != 0) return
    val idx = pickBranch(pcts, cycle, seed)
    val b = Geo.branch(idx)
    val side = if (idx % 2 == 1) 1f else -1f
    val perch = Geo.pt(b, 0.86f).let { Offset(it.x, it.y - 7f) }
    val start = Offset(perch.x + side * 230f, perch.y - 210f)
    val color = BIRD_COLORS[(cycle + seed) % BIRD_COLORS.size]
    var pos = perch
    var face = -side
    var flying = false
    when {
        t < 3f -> {
            val e = ease(t / 3f)
            pos = Offset(start.x + (perch.x - start.x) * e, start.y + (perch.y - start.y) * e - sin(e * PI.toFloat()) * 18f)
            flying = t < 2.7f
        }
        t < 11f -> { pos = perch; face = if (t < 7f) -side else side }
        else -> {
            val e = (t - 11f) / 3f
            val e2 = e * e
            pos = Offset(perch.x + (start.x - perch.x) * e2, perch.y + (start.y - perch.y) * e2 - 10f * sin(e * PI.toFloat()))
            face = side
            flying = true
        }
    }
    val bob = if (!flying && (tSec * 1.3f) % 1f < 0.3f) sin(tSec * 18f) * 1.5f else 0f
    withTransform({ translate(pos.x, pos.y) }) {
        val f = face
        if (!flying) {
            drawLine(Color(0xFF3A2A1A), Offset(-3f * f, 4f), Offset(-3f * f, 9f), 1.5f)
            drawLine(Color(0xFF3A2A1A), Offset(3f * f, 4f), Offset(3f * f, 9f), 1.5f)
        }
        drawLine(color, Offset(-7f * f, 0f), Offset(-21f * f, if (flying) 2f else 5f), 4f, StrokeCap.Round)
        drawOval(color, Offset(-10f, -5.5f), Size(20f, 11f))
        drawCircle(color, 5.5f, Offset(10f * f, -4f + bob))
        val beak = Path().apply {
            moveTo(14.5f * f, -5f + bob); lineTo(21f * f, -3f + bob); lineTo(14.5f * f, -1.5f + bob); close()
        }
        drawPath(beak, Color(0xFFF2A33A))
        drawCircle(Color.Black, 1.2f, Offset(11.5f * f, -5f + bob))
        drawOval(Color(0x55FFFFFF), Offset(-3f, 0f), Size(11f, 4f))
        val wingY = if (flying) sin(tSec * 26f) * 12f else 0f
        if (flying) {
            val wing = Path().apply {
                moveTo(-3f, -2f); lineTo(-9f * f, -2f - 4f - wingY); lineTo(4f, -3f); close()
            }
            drawPath(wing, Color(0xFF2B2B2B).copy(alpha = 0.55f))
        } else {
            drawOval(Color(0x33000000), Offset(-8f, -3f), Size(13f, 6f))
        }
    }
}

private fun quadD(b: FloatArray, t: Float): Offset {
    val u = 1f - t
    return Offset(
        2f * u * (b[2] - b[0]) + 2f * t * (b[4] - b[2]),
        2f * u * (b[3] - b[1]) + 2f * t * (b[5] - b[3])
    )
}

private fun DrawScope.squirrel(n: Int, tSec: Float, gate: Int, pcts: FloatArray, ripe: IntArray) {
    val period = 30f
    val u = tSec % 60f
    val cycle = (u / period).toInt()
    val t = u % period
    if (t > 18f || cycle % gate != 0) return
    val target = if (ripe.isNotEmpty()) ripe[cycle % ripe.size] else pickBranch(pcts, cycle, 1)
    val b = Geo.branch(target)
    val baseY = 498f
    val junction = b[1]
    var pos: Offset
    var dir: Offset
    var nibble = 0f
    val tm = 0.55f
    when {
        t < 5f -> { val e = t / 5f; pos = Offset(200f, baseY + (junction - baseY) * e); dir = Offset(0f, -1f) }
        t < 8f -> { val e = (t - 5f) / 3f; pos = Geo.pt(b, tm * e); dir = quadD(b, tm * e) }
        t < 11f -> { pos = Geo.pt(b, tm); dir = quadD(b, tm); nibble = sin(t * 16f) }
        t < 14f -> { val e = (t - 11f) / 3f; val k = tm * (1f - e); pos = Geo.pt(b, k); dir = Offset(-quadD(b, k).x, -quadD(b, k).y) }
        else -> { val e = (t - 14f) / 4f; pos = Offset(200f, junction + (baseY - junction) * e); dir = Offset(0f, 1f) }
    }
    val ang = (atan2(dir.x, -dir.y) * 180f / PI.toFloat())
    val orange = Color(0xFFC8662B)
    val dark = Color(0xFF9A4A1C)
    withTransform({ translate(pos.x, pos.y - 4f); rotate(ang, Offset.Zero); scale(1.25f, 1.25f, Offset.Zero) }) {
        drawOval(dark, Offset(-3f, 2f), Size(11f, 24f))
        drawOval(Color(0xFFE8A06A), Offset(0f, 18f), Size(6f, 8f))
        drawOval(orange, Offset(-5f, -9f), Size(10f, 18f))
        drawOval(Color(0xFFF1D2B0), Offset(-2.5f, -6f), Size(5f, 10f))
        val hy = -12f + nibble * 1.2f
        drawCircle(orange, 4.6f, Offset(0f, hy))
        drawCircle(dark, 1.8f, Offset(-3.2f, hy + 1.5f))
        drawCircle(dark, 1.8f, Offset(3.2f, hy + 1.5f))
        drawCircle(Color.Black, 1f, Offset(-2f, hy - 0.5f))
        drawCircle(Color.Black, 1f, Offset(2f, hy - 0.5f))
        drawCircle(Color(0xFF3A2A1A), 1f, Offset(0f, hy - 4.2f))
        drawLine(dark, Offset(-4f, -3f), Offset(-7f, 0f), 2f, StrokeCap.Round)
        drawLine(dark, Offset(4f, -3f), Offset(7f, 0f), 2f, StrokeCap.Round)
        drawLine(dark, Offset(-4f, 7f), Offset(-7f, 10f), 2f, StrokeCap.Round)
        drawLine(dark, Offset(4f, 7f), Offset(7f, 10f), 2f, StrokeCap.Round)
    }
}
