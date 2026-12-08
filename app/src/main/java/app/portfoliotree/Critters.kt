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

private val BIRD_COLORS = listOf(Color(0xFF3B82C4), Color(0xFFD64545), Color(0xFFE8B832), Color(0xFF6A5ACD))

private fun ease(u: Float): Float { val v = 1f - u.coerceIn(0f, 1f); return 1f - v * v * v }

/** Birds land on branches and a squirrel climbs around. Drawn in tree space. tSec loops every 60 s. */
fun DrawScope.drawCritters(s: AppState, tSec: Float) {
    val n = s.holdings.size
    if (n == 0 || tSec < 0f) return
    bird(n, tSec, 20f, 0f, 3)
    bird(n, tSec, 30f, 12f, 11)
    squirrel(n, tSec)
}

private fun DrawScope.bird(n: Int, tSec: Float, period: Float, offset: Float, seed: Int) {
    val u = (tSec + offset) % 60f
    val cycle = (u / period).toInt()
    val t = u % period
    if (t > 14f) return
    val idx = (cycle * 5 + seed) % n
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

private fun DrawScope.squirrel(n: Int, tSec: Float) {
    val period = 30f
    val u = tSec % 60f
    val cycle = (u / period).toInt()
    val t = u % period
    if (t > 18f) return
    val b = Geo.branch((cycle * 3 + 1) % n)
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
