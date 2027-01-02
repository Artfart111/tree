package app.portfoliotree

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Which way a company's yearly profits are heading. Shown only, never scored. */
enum class ProfitTrend(val text: String, val meaning: String) {
    LOSS("▼ ขาดทุน", "ปีล่าสุดขาดทุน"),
    BACK("↗ เพิ่งฟื้น", "เคยขาดทุนหรือกำไรหายไปเกินครึ่ง ตอนนี้ดีขึ้น ต้องดูว่าฟื้นต่อเนื่องไหม"),
    PEAK("⚠ อาจใกล้พีค", "กำไรล่าสุดเกิน 2 เท่าของค่าเฉลี่ย 4 ปีก่อนหน้า หุ้นที่โตเร็วจริงก็ติดป้ายนี้ได้"),
    UP("▲ ขาขึ้น", "กำไรล่าสุดสูงกว่าค่าเฉลี่ย 3 ปีก่อนหน้า"),
    FLAT("▬ ทรงตัว", "กำไรล่าสุดใกล้เคียงช่วง 3 ปีก่อนหน้า หรือยังไม่ชัดเจน"),
    DOWN("▼ ขาลง", "กำไรล่าสุดต่ำกว่าค่าเฉลี่ย 3 ปีก่อนหน้า");

    companion object {
        /** Latest profit against the average of the 4 years before, the same limit as PEAK in scripts/valuation.py. */
        private const val PEAK_TIMES = 2.0

        /** [v]: yearly profits, oldest first. */
        fun of(v: List<Double>): ProfitTrend? {
            if (v.size < 3) return null
            val now = v.last()
            val before = v.dropLast(1)
            val three = before.takeLast(3)
            val base = three.average()
            val rising = now > base * 1.05 && now >= before.last() * 0.98
            return when {
                now <= 0 -> LOSS
                // far above even the best earlier year: a boom, also when a loss came shortly before it
                before.size >= 4 && before.max() > 0 && now > PEAK_TIMES * before.max() -> PEAK
                three.any { it <= 0 } || (rising && now < 0.5 * before.max()) -> BACK
                before.size >= 4 && now > PEAK_TIMES * before.takeLast(4).average() -> PEAK
                rising -> UP
                now < base * 0.95 && now < before.last() -> DOWN
                else -> FLAT
            }
        }
    }
}

/** Small bars of yearly profits with one word for the direction; tap for the meaning. */
@Composable
internal fun ProfitChart(v: List<Double>, modifier: Modifier = Modifier) {
    var open by remember(v) { mutableStateOf(false) }
    val trend = ProfitTrend.of(v)
    val color = when (trend) {
        ProfitTrend.UP -> Tone.green
        ProfitTrend.PEAK -> Tone.yellow
        ProfitTrend.LOSS, ProfitTrend.DOWN -> Tone.red
        ProfitTrend.BACK -> Tone.accent
        else -> Tone.muted
    }
    // a dip of up to 2% counts as holding steady, as in scripts/quality.py
    val fell = v.mapIndexed { i, x -> x < 0 || (i > 0 && x < v[i - 1] - 0.02 * kotlin.math.abs(v[i - 1])) }
    val held = v.zipWithNext { a, b -> if (a > 0) b / a - 1 >= -0.02 else b > a }
    Column(modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tapLabel("กำไรรายปี", open), fontSize = 13.sp, color = Tone.ink, modifier = Modifier.weight(1f))
            if (trend != null) Text(trend.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
        Canvas(Modifier.fillMaxWidth().height(52.dp).padding(top = 8.dp)) {
            val high = maxOf(v.max(), 0.0)
            val low = minOf(v.min(), 0.0)
            val unit = if (high > low) size.height / (high - low) else 0.0
            val zero = (high * unit).toFloat()
            val step = size.width / v.size
            val gap = 3.dp.toPx()
            v.forEachIndexed { i, x ->
                val h = maxOf((kotlin.math.abs(x) * unit).toFloat(), 2.dp.toPx())
                drawRoundRect(if (fell[i]) Tone.red else Tone.green, Offset(i * step + gap, if (x >= 0) minOf(zero, size.height) - h else zero), Size(step - 2 * gap, h), CornerRadius(3.dp.toPx()))
            }
            if (low < 0) drawLine(Tone.edge, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
        }
        Row(Modifier.padding(top = 4.dp)) {
            Text("${v.size - 1} ปีก่อน", fontSize = 11.sp, color = Tone.muted)
            Text("ไม่ลด ${held.count { it }}/${held.size} ปี", fontSize = 11.sp, color = Tone.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
            Text("ล่าสุด", fontSize = 11.sp, color = Tone.muted)
        }
        if (open) Text((trend?.let { it.meaning + "\n" } ?: "") + "เขียว = โตหรือทรงตัว · แดง = ลดลงหรือขาดทุน · ไม่ใช้คิดคะแนน", fontSize = 12.sp, color = Tone.muted, modifier = Modifier.padding(top = 4.dp))
    }
}
