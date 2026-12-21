package app.portfoliotree

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale

class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double)

class ChartData(
    val d: List<Candle>, val w: List<Candle>, val m: List<Candle>,
    val dEma: List<Double?>, val wEma: List<Double?>
)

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

    /** Full history in three timeframes (the EMA is computed over all of it so it is warm). */
    suspend fun load(sym: String): ChartData = withContext(Dispatchers.IO) {
        val names = if (sym == "SET50") listOf("^SET50.BK", "^SET.BK") else listOf(sym)
        var last: Exception? = null
        for (n in names) {
            try {
                val (d, w, m) = coroutineScope {
                    val a = async { candles(n, "max", "1d") }
                    val b = async { candles(n, "max", "1wk") }
                    val c = async { candles(n, "max", "1mo") }
                    Triple(a.await(), b.await(), c.await())
                }
                if (d.isEmpty() && w.isEmpty()) continue
                return@withContext ChartData(d, w, m, emaSeries(d), emaSeries(w))
            } catch (e: CancellationException) {
                throw e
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

private fun monthOf(t: Long): String =
    java.text.SimpleDateFormat("MMM yy", Locale.US).format(java.util.Date(t * 1000))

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

private val TF_LABELS = listOf("Day", "Week", "Month")
private val RANGE_LABELS = listOf("1 ปี", "5 ปี", "Max")
/** Candles shown for each timeframe (day, week, month) and range (1 year, 5 years, all). */
private val PRESETS = listOf(listOf(252, 1260, Int.MAX_VALUE), listOf(52, 260, Int.MAX_VALUE), listOf(12, 60, Int.MAX_VALUE))

@Composable
private fun ChartChip(label: String, on: Boolean, click: () -> Unit) {
    Text(
        label, fontSize = 13.sp, color = if (on) Color.White else Color(0xFF111827),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFF13233F) else Color.White)
            .clickable { click() }.padding(horizontal = 14.dp, vertical = 6.dp)
    )
}

@Composable
fun ChartScreen(sym: String, title: String, onBack: () -> Unit) {
    var data by remember(sym) { mutableStateOf<ChartData?>(null) }
    var error by remember(sym) { mutableStateOf<String?>(null) }
    var tryNo by remember(sym) { mutableStateOf(0) }
    var tf by remember { mutableStateOf(0) }
    var rangeIdx by remember { mutableStateOf(0) }
    BackHandler(onBack = onBack)

    LaunchedEffect(sym, tryNo) {
        error = null
        try { data = ChartLoader.load(sym) } catch (e: CancellationException) { throw e } catch (e: Exception) {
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
                Text("กำลังโหลดประวัติราคาทั้งหมด…", fontSize = 12.sp, color = Color(0xFF4B5563))
            }
            return@Column
        }

        val cs = when (tf) { 0 -> d.d; 1 -> d.w; else -> d.m }
        val total = cs.size
        val weekLine = remember(d, tf) { if (tf == 1) d.wEma else cs.map { emaAt(d.w, d.wEma, it.t) } }
        val dayLine = remember(d, tf) { if (tf == 0) d.dEma else cs.map { emaAt(d.d, d.dEma, it.t) } }
        val presetCount = minOf(PRESETS[tf][rangeIdx], maxOf(total, 1)).toFloat()
        var count by remember(tf, rangeIdx, total) { mutableStateOf(presetCount) }
        var right by remember(tf, rangeIdx, total) { mutableStateOf(total + presetCount * 0.03f) }
        var sel by remember(sym, tf) { mutableStateOf<Int?>(null) }

        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TF", fontSize = 12.sp, color = Color(0xFF4B5563), modifier = Modifier.width(34.dp))
            TF_LABELS.forEachIndexed { i, l -> ChartChip(l, tf == i) { tf = i } }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ช่วง", fontSize = 12.sp, color = Color(0xFF4B5563), modifier = Modifier.width(34.dp))
            RANGE_LABELS.forEachIndexed { i, l -> ChartChip(l, rangeIdx == i) { rangeIdx = i } }
        }
        if (total == 0) {
            Text("ไม่มีข้อมูลราคา", fontSize = 13.sp, color = Color(0xFF4B5563), modifier = Modifier.padding(top = 16.dp))
            return@Column
        }

        val idx = (sel ?: (total - 1)).coerceIn(0, total - 1)
        val cur = cs[idx]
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
                .pointerInput(tf, rangeIdx, total) {
                    detectTapGestures(
                        onTap = { o ->
                            val pw = size.width - 56.dp.toPx()
                            sel = (right - count + (o.x / pw) * count).toInt().coerceIn(0, total - 1)
                        },
                        onDoubleTap = { count = presetCount; right = total + presetCount * 0.03f; sel = null }
                    )
                }
                .pointerInput(tf, rangeIdx, total) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val pw = size.width - 56.dp.toPx()
                        val cx = centroid.x.coerceIn(0f, pw)
                        val oldCount = count
                        val newCount = (oldCount / zoom).coerceIn(8f, maxOf(total.toFloat(), 8f) * 1.15f)
                        val idxAtC = right - oldCount * (pw - cx) / pw
                        val r = idxAtC + newCount * (pw - cx) / pw - pan.x * newCount / pw
                        count = newCount
                        right = r.coerceIn(minOf(newCount, total.toFloat()) * 0.3f, total + newCount * 0.15f)
                    }
                }
        ) {
            val padR = 56.dp.toPx()
            val padV = 10.dp.toPx()
            val padB = 20.dp.toPx()
            val w = size.width - padR
            val h = size.height - padV - padB
            val step = w / count
            fun x(i: Int) = w - (right - i - 0.5f) * step
            val first = kotlin.math.floor(right - count).toInt().coerceAtLeast(0)
            val last = (kotlin.math.ceil(right).toInt() - 1).coerceAtMost(total - 1)
            if (first > last) return@Canvas
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (i in first..last) {
                lo = minOf(lo, cs[i].l); hi = maxOf(hi, cs[i].h)
                weekLine[i]?.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
                dayLine[i]?.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
            }
            val span = (hi - lo).takeIf { it > 0 } ?: 1.0
            lo -= span * 0.05
            hi += span * 0.05
            fun y(v: Double) = (padV + (hi - v) / (hi - lo) * h).toFloat()

            val paint = android.graphics.Paint().apply { color = 0xFF4B5563.toInt(); textSize = 10.sp.toPx(); isAntiAlias = true }
            for (g in 0..4) {
                val v = lo + (hi - lo) * g / 4
                drawLine(C_GRID, Offset(0f, y(v)), Offset(w, y(v)), 1f)
                drawIntoCanvas { it.nativeCanvas.drawText(px(v), w + 4.dp.toPx(), y(v) + 4.dp.toPx(), paint) }
            }
            for (k in 0..3) {
                val i = (right - count + count * k / 3f).toInt().coerceIn(0, total - 1)
                val label = monthOf(cs[i].t)
                val tw = paint.measureText(label)
                val px0 = (w * k / 3f - tw / 2).coerceIn(2f, w - tw - 2f)
                drawIntoCanvas { it.nativeCanvas.drawText(label, px0, size.height - 5.dp.toPx(), paint) }
            }
            clipRect(0f, 0f, w, size.height - padB) {
                val bw = (step * 0.62f).coerceIn(1f, 40f)
                for (i in first..last) {
                    val c = cs[i]
                    val col = if (c.c >= c.o) C_UP else C_DOWN
                    val xi = x(i)
                    drawLine(col, Offset(xi, y(c.h)), Offset(xi, y(c.l)), 1.2f)
                    val top = y(maxOf(c.o, c.c))
                    val bot = y(minOf(c.o, c.c))
                    drawRect(col, Offset(xi - bw / 2, top), Size(bw, (bot - top).coerceAtLeast(1.2f)))
                }
                fun line(vals: List<Double?>, col: Color) {
                    var prev: Offset? = null
                    for (i in maxOf(first - 1, 0)..minOf(last + 1, total - 1)) {
                        val v = vals[i]
                        if (v == null) { prev = null; continue }
                        val p = Offset(x(i), y(v))
                        prev?.let { drawLine(col, it, p, 3f) }
                        prev = p
                    }
                }
                line(weekLine, C_WEEK)
                line(dayLine, C_DAY)
                if (sel != null) drawLine(Color(0xFF9CA3AF), Offset(x(idx), 0f), Offset(x(idx), size.height), 1.5f)
            }
        }
        Text(
            "ลากนิ้วเดียว = เลื่อนกราฟ · สองนิ้วถ่าง/หุบ = ซูม · แตะ = ดูราคาแท่งนั้น · แตะสองครั้ง = รีเซ็ตซูม · เส้นน้ำเงิน = EMA200 สัปดาห์ · เส้นส้ม = EMA200 วัน (เริ่มขึ้นเมื่อมีข้อมูลครบ 200 แท่ง) · ข้อมูลจาก Yahoo Finance",
            fontSize = 11.sp, color = Color(0xFF4B5563), lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp)
        )
    }
}
