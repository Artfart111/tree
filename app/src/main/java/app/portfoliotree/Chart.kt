package app.portfoliotree

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double)

class ChartData(val daily: List<Candle>, val weekly: List<Candle>, val dailyEma: List<Double?>, val weeklyEma: List<Double?>)

object ChartLoader {
    private fun candles(sym: String, range: String, interval: String): List<Candle> {
        val res = YF.chart(sym, range, interval)
        val ts = res.optJSONArray("timestamp") ?: return emptyList()
        val q = res.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
        val o = q.getJSONArray("open")
        val h = q.getJSONArray("high")
        val l = q.getJSONArray("low")
        val c = q.getJSONArray("close")
        val out = ArrayList<Candle>()
        for (i in 0 until ts.length()) {
            if (o.isNull(i) || h.isNull(i) || l.isNull(i) || c.isNull(i)) continue
            out.add(Candle(ts.getLong(i), o.getDouble(i), h.getDouble(i), l.getDouble(i), c.getDouble(i)))
        }
        return out
    }

    /** 200-period EMA per candle (null until 200 candles exist), same seeding as the score's EMA200. */
    fun emaSeries(cs: List<Candle>): List<Double?> {
        val out = ArrayList<Double?>(cs.size)
        if (cs.size < 200) { repeat(cs.size) { out.add(null) }; return out }
        val k = 2.0 / 201.0
        var e = cs.subList(0, 200).sumOf { it.c } / 200
        for (i in cs.indices) {
            when {
                i < 199 -> out.add(null)
                i == 199 -> out.add(e)
                else -> { e = cs[i].c * k + e * (1 - k); out.add(e) }
            }
        }
        return out
    }

    suspend fun load(sym: String): ChartData = withContext(Dispatchers.IO) {
        val names = if (sym == "SET50") listOf("^SET50.BK", "^SET.BK") else listOf(sym)
        var last: Exception? = null
        for (n in names) {
            try {
                val d = candles(n, "5y", "1d")
                val w = candles(n, "10y", "1wk")
                if (d.isEmpty() && w.isEmpty()) continue
                return@withContext ChartData(d, w, emaSeries(d), emaSeries(w))
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("no data")
    }
}

/** Opens the candlestick chart screen (provided by FundsRoot). */
val LocalChart = androidx.compose.runtime.staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

/** Small chart button shown at the right of every stock / ETF row. */
@Composable
fun ChartBtn(sym: String, title: String) {
    val open = LocalChart.current
    Text(
        "📈", fontSize = 15.sp,
        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFECEEF1))
            .clickable { open(sym, title) }.padding(horizontal = 8.dp, vertical = 6.dp)
    )
}

private val C_UP = Color(0xFF16A34A)
private val C_DOWN = Color(0xFFDC2626)
private val C_WEEK = Color(0xFF2563EB)
private val C_DAY = Color(0xFFEA580C)
private val C_GRID = Color(0xFFE5E7EB)

private fun dateOf(t: Long): String =
    java.text.SimpleDateFormat("d MMM yyyy", Locale.US).format(java.util.Date(t * 1000))

private fun px(x: Double): String = String.format(Locale.US, if (x >= 1000) "%,.0f" else "%.2f", x)

/** EMA value of another timeframe at time t (latest value at or before t, forward-filled). */
private fun emaAt(cs: List<Candle>, ema: List<Double?>, t: Long): Double? {
    var lo = 0
    var hi = cs.size - 1
    var best = -1
    while (lo <= hi) {
        val m = (lo + hi) / 2
        if (cs[m].t <= t) { best = m; lo = m + 1 } else hi = m - 1
    }
    return if (best >= 0) ema[best] else null
}

@Composable
fun ChartScreen(sym: String, title: String, onBack: () -> Unit) {
    var data by remember(sym) { mutableStateOf<ChartData?>(null) }
    var error by remember(sym) { mutableStateOf<String?>(null) }
    var tryNo by remember(sym) { mutableStateOf(0) }
    var weeklyTf by remember { mutableStateOf(false) }
    var rangeIdx by remember { mutableStateOf(1) }
    var sel by remember(sym, weeklyTf, rangeIdx) { mutableStateOf<Int?>(null) }
    BackHandler(onBack = onBack)

    LaunchedEffect(sym, tryNo) {
        error = null
        try { data = ChartLoader.load(sym) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = "โหลดกราฟไม่สำเร็จ ตรวจอินเทอร์เน็ตแล้วลองใหม่"
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onBack) { Text("‹ กลับ") }
        Text(sym, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
        Text(title, fontSize = 13.sp, color = Color(0xFF4B5563))
        val d = data
        if (d == null) {
            if (error != null) {
                Text(error.orEmpty(), fontSize = 13.sp, color = Color(0xFF8A3A06), modifier = Modifier.padding(top = 16.dp))
                TextButton({ tryNo++ }) { Text("ลองใหม่") }
            } else {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFF13233F)) }
            }
            return@Column
        }

        val ranges = if (weeklyTf) listOf("1 ปี" to 52, "2 ปี" to 104, "4 ปี" to 208) else listOf("3 เดือน" to 66, "1 ปี" to 252, "2 ปี" to 504)
        val cs = if (weeklyTf) d.weekly else d.daily
        val emaOwn = if (weeklyTf) d.weeklyEma else d.dailyEma
        val n = minOf(ranges[rangeIdx].second, cs.size)
        val from = cs.size - n
        val vis = cs.subList(from, cs.size)
        val weekLine = vis.mapIndexed { i, c -> if (weeklyTf) emaOwn[from + i] else emaAt(d.weekly, d.weeklyEma, c.t) }
        val dayLine = vis.mapIndexed { i, c -> if (!weeklyTf) emaOwn[from + i] else emaAt(d.daily, d.dailyEma, c.t) }

        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("แท่งรายวัน" to false, "แท่งรายสัปดาห์" to true).forEach { (label, w) ->
                val on = weeklyTf == w
                Text(
                    label, fontSize = 13.sp, color = if (on) Color.White else Color(0xFF111827),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFF13233F) else Color.White)
                        .clickable { weeklyTf = w; rangeIdx = 1 }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            ranges.forEachIndexed { i, (label, _) ->
                val on = rangeIdx == i
                Text(
                    label, fontSize = 13.sp, color = if (on) Color.White else Color(0xFF111827),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFF13233F) else Color.White)
                        .clickable { rangeIdx = i }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        if (vis.isEmpty()) {
            Text("ไม่มีข้อมูลราคา", fontSize = 13.sp, color = Color(0xFF4B5563), modifier = Modifier.padding(top = 16.dp))
            return@Column
        }

        val idx = (sel ?: (vis.size - 1)).coerceIn(0, vis.size - 1)
        val cur = vis[idx]
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text(
                dateOf(cur.t) + "  เปิด " + px(cur.o) + " · สูง " + px(cur.h) + " · ต่ำ " + px(cur.l) + " · ปิด " + px(cur.c),
                fontSize = 12.sp, color = Color(0xFF111827)
            )
            Row {
                Text("EMA200 สัปดาห์ " + (weekLine[idx]?.let { px(it) } ?: "–"), fontSize = 12.sp, color = C_WEEK, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("EMA200 วัน " + (dayLine[idx]?.let { px(it) } ?: "–"), fontSize = 12.sp, color = C_DAY, fontWeight = FontWeight.SemiBold)
            }
        }

        Canvas(
            Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
                .pointerInput(vis.size) {
                    detectTapGestures { o -> sel = ((o.x / size.width) * vis.size).toInt().coerceIn(0, vis.size - 1) }
                }
                .pointerInput(vis.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> sel = ((o.x / size.width) * vis.size).toInt().coerceIn(0, vis.size - 1) },
                        onHorizontalDrag = { ch, _ -> sel = ((ch.position.x / size.width) * vis.size).toInt().coerceIn(0, vis.size - 1) }
                    )
                }
        ) {
            val padR = 56.dp.toPx()
            val padV = 10.dp.toPx()
            val w = size.width - padR
            val h = size.height - 2 * padV
            var lo = vis.minOf { it.l }
            var hi = vis.maxOf { it.h }
            for (v in weekLine) if (v != null) { lo = minOf(lo, v); hi = maxOf(hi, v) }
            for (v in dayLine) if (v != null) { lo = minOf(lo, v); hi = maxOf(hi, v) }
            val span = (hi - lo).takeIf { it > 0 } ?: 1.0
            lo -= span * 0.04
            hi += span * 0.04
            fun y(v: Double) = (padV + (hi - v) / (hi - lo) * h).toFloat()
            val step = w / vis.size
            fun x(i: Int) = step * (i + 0.5f)

            val paint = android.graphics.Paint().apply { color = 0xFF4B5563.toInt(); textSize = 10.sp.toPx(); isAntiAlias = true }
            for (g in 0..4) {
                val v = lo + (hi - lo) * g / 4
                drawLine(C_GRID, Offset(0f, y(v)), Offset(w, y(v)), 1f)
                drawIntoCanvas { it.nativeCanvas.drawText(px(v), w + 4.dp.toPx(), y(v) + 4.dp.toPx(), paint) }
            }
            val bw = (step * 0.62f).coerceAtLeast(1f)
            vis.forEachIndexed { i, c ->
                val col = if (c.c >= c.o) C_UP else C_DOWN
                drawLine(col, Offset(x(i), y(c.h)), Offset(x(i), y(c.l)), 1.2f)
                val top = y(maxOf(c.o, c.c))
                val bot = y(minOf(c.o, c.c))
                drawRect(col, Offset(x(i) - bw / 2, top), Size(bw, (bot - top).coerceAtLeast(1.2f)))
            }
            fun line(vals: List<Double?>, col: Color) {
                var prev: Offset? = null
                vals.forEachIndexed { i, v ->
                    if (v == null) { prev = null; return@forEachIndexed }
                    val p = Offset(x(i), y(v))
                    prev?.let { drawLine(col, it, p, 3f) }
                    prev = p
                }
            }
            line(weekLine, C_WEEK)
            line(dayLine, C_DAY)
            if (sel != null) {
                drawLine(Color(0xFF9CA3AF), Offset(x(idx), 0f), Offset(x(idx), size.height), 1.5f, pathEffect = null)
            }
        }
        Text(
            "แตะหรือลากบนกราฟเพื่อดูราคาแต่ละแท่ง · เส้นน้ำเงิน = EMA200 สัปดาห์ · เส้นส้ม = EMA200 วัน (ต้องมีข้อมูลครบ 200 แท่งก่อนจึงเริ่มขึ้นเส้น) · ข้อมูลจาก Yahoo Finance",
            fontSize = 11.sp, color = Color(0xFF4B5563), lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp)
        )
    }
}
