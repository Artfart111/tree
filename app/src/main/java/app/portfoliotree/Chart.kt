package app.portfoliotree

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

class ChartData(
    val d: List<Candle>, val w: List<Candle>, val m: List<Candle>,
    val dEma: List<Double?>, val wEma: List<Double?>, val stage: StageInfo?
)

/** Times to buy bit by bit: weekly candles touching the weekly EMA200. Shown only, never part of the score. */
object DcaZone {
    /** Touches this many weeks apart or less belong to one ring. */
    private const val JOIN = 8
    private fun touch(c: Candle, e: Double?) = e != null && c.l <= e && e <= c.h

    /** First and last week of every zone. */
    fun zones(w: List<Candle>, ema: List<Double?>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (i in w.indices) if (touch(w[i], ema[i])) {
            val p = out.lastOrNull()
            if (p != null && i - p.last <= JOIN) out[out.size - 1] = p.first..i else out.add(i..i)
        }
        return out
    }

    /** Touched this week or last, and the price is still within 5% of the line. Same rule as dca_zone in fund_scan.py. */
    fun now(w: List<Candle>, ema: List<Double?>): Boolean {
        val e = ema.lastOrNull() ?: return false
        return (maxOf(w.size - 2, 0) until w.size).any { touch(w[it], ema[it]) } && abs(w.last().c / e - 1) <= 0.05
    }

    /** The zones of [w] as positions in [cs], the daily or weekly candles on the chart. */
    fun on(cs: List<Candle>, w: List<Candle>, zones: List<IntRange>): List<IntRange> = zones.mapNotNull { z ->
        val a = cs.binarySearchBy(w[z.first].t) { it.t }.let { if (it < 0) -it - 1 else it }
        val b = cs.binarySearchBy(w[z.last].t + 6 * 86400) { it.t }.let { if (it < 0) -it - 2 else it }
        if (a <= b && a < cs.size) a..b else null
    }
}

object ChartLoader {
    /** DCA zone and stage for names scanned on the phone; the cloud sends them for the rest. */
    fun weeklyMarks(sym: String): Pair<Boolean, Int> = candles(sym, "1wk").let { Pair(DcaZone.now(it, emaSeries(it)), Stages.of(it)?.now ?: 0) }


    private fun candles(sym: String, interval: String): List<Candle> {
        val res = YF.chartAll(sym, interval)
        val ts = res.optJSONArray("timestamp") ?: return emptyList()
        val q = res.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
        val o = q.getJSONArray("open")
        val h = q.getJSONArray("high")
        val l = q.getJSONArray("low")
        val c = q.getJSONArray("close")
        val v = q.optJSONArray("volume")
        val out = ArrayList<Candle>()
        for (i in 0 until ts.length()) {
            if (o.isNull(i) || h.isNull(i) || l.isNull(i) || c.isNull(i)) continue
            val vol = if (v == null || v.isNull(i)) 0.0 else v.optDouble(i, 0.0)
            out.add(Candle(ts.getLong(i), o.getDouble(i), h.getDouble(i), l.getDouble(i), c.getDouble(i), vol))
        }
        val zone = runCatching { ZoneId.of(res.optJSONObject("meta")?.optString("exchangeTimezoneName").orEmpty()) }
            .getOrDefault(ZoneId.of("America/New_York"))
        return mergeLive(out, interval, zone)
    }

    /**
     * Yahoo appends the live quote as an extra row stamped with the last trade time, so the current
     * day / week / month can show up twice. Fold that row into the candle it belongs to; otherwise
     * the last candle holds one day only and its close is counted twice in the EMA.
     */
    fun mergeLive(cs: List<Candle>, interval: String, zone: ZoneId): List<Candle> {
        if (cs.size < 2) return cs
        val a = cs[cs.size - 2]
        val b = cs[cs.size - 1]
        val da = Instant.ofEpochSecond(a.t).atZone(zone).toLocalDate()
        val db = Instant.ofEpochSecond(b.t).atZone(zone).toLocalDate()
        val same = when (interval) {
            "1wk" -> ChronoUnit.DAYS.between(da, db) < 7
            "1mo" -> da.year == db.year && da.month == db.month
            else -> da == db
        }
        if (!same) return cs
        // the period candle normally includes the live day's volume already, so do not add it again
        return cs.dropLast(2) + Candle(a.t, a.o, maxOf(a.h, b.h), minOf(a.l, b.l), b.c, maxOf(a.v, b.v))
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
                    val a = async { candles(n, "1d") }
                    val b = async { candles(n, "1wk") }
                    val c = async { candles(n, "1mo") }
                    Triple(a.await(), b.await(), c.await())
                }
                if (d.isEmpty() && w.isEmpty()) continue
                return@withContext ChartData(d, w, m, emaSeries(d), emaSeries(w), Stages.of(w))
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
        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(10.dp)).background(Tone.card)
            .border(1.dp, TAP_EDGE, RoundedCornerShape(10.dp))
            .clickable { open(sym, title) }.padding(horizontal = 8.dp, vertical = 6.dp)
    )
}

private val C_UP = Color(0xFF26A69A)
private val C_DOWN = Color(0xFFEF5350)
private val C_WEEK = Color(0xFF6E9BFF)
private val C_DAY = Color(0xFFFF9800)
private val C_GRID = Color(0xFF263857)
private val C_TAG = Color(0xFFDCE6F7)
private val PAD_R = 60.dp
private val C_FIBO = Color(0xFFD7A6FF)
private val FIBO = listOf(0.382, 0.5, 0.618)
internal val STAGE_NAMES = listOf("", "สร้างฐาน", "ขาขึ้น", "เริ่มอ่อนแรง", "ขาลง")
internal val STAGE_COLORS = listOf(Color.Transparent, Color(0xFF7C9BFF), Color(0xFF45C486), Color(0xFFE8B931), Color(0xFFEF6B66))

/** Stage of every candle on the chart (0 = none). A monthly candle takes the last week that started in it. */
private fun stageOf(cs: List<Candle>, w: List<Candle>, weeks: IntArray, monthly: Boolean): IntArray {
    var j = -1
    return IntArray(cs.size) { i ->
        val until = if (!monthly) cs[i].t else if (i + 1 < cs.size) cs[i + 1].t - 1 else Long.MAX_VALUE
        while (j + 1 < w.size && w[j + 1].t <= until) j++
        if (j < 0) 0 else weeks[j]
    }
}

/** What the stage means and this asset's own habits; opens from the stage label. */
private fun stageNotes(s: StageInfo): List<Pair<String, String>> {
    val pct = { x: Double -> String.format(Locale.US, "%.0f%%", x * 100) }
    val fall = 1 - s.last / s.high
    val back = if (s.high > s.low) (s.high - s.last) / (s.high - s.low) else 0.0
    return listOfNotNull(
        "ตอนนี้" to when (s.now) {
            1 -> "หยุดลงแล้ว กำลังสร้างฐาน ยังไม่ยืนยันขาขึ้น อาจกลับลงได้"
            2 -> "แนวโน้มขาขึ้น"
            3 -> "หยุดขึ้นแล้ว ยังไม่ยืนยันขาลง ถ้าขึ้นต่อจะกลับเป็น Stage 2"
            else -> "แนวโน้มขาลง ถ้าจะซื้อให้ทยอยช้าๆ อาจลงต่อ\nไม่ใช่สัญญาณขาย: ทดสอบย้อนหลังแล้ว ขายตอนนี้มักแพ้ถือยาว"
        },
        if (s.next > 0 && s.passed >= 3) "ใกล้เปลี่ยน" to "อาจเป็น Stage ${s.next} ${STAGE_NAMES[s.next]} (ครบ ${s.passed} จาก ${Stages.CONFIRM} สัปดาห์)" else null,
        "นิสัย" to (if (s.swing < 0.04) "นิ่ง" else if (s.swing < 0.065) "ปานกลาง" else "เหวี่ยงแรง") + " ปกติแกว่ง " + pct(s.swing) + " ต่อสัปดาห์",
        "RSI" to String.format(Locale.US, "ตอนนี้ %.0f · ปกติ %.0f–%.0f", s.rsi, s.rsiLow, s.rsiHigh),
        s.flow?.let { "แรงซื้อขาย 26 สัปดาห์" to if (it > 0.1) "ซื้อมากกว่าขาย" else if (it < -0.1) "ขายมากกว่าซื้อ" else "ใกล้เคียงกัน" },
        "ย่อจากยอด 5 ปี" to pct(fall) + " · คืนกำไรของขาขึ้นรอบนั้น " + (if (back > 1) "หมดแล้ว" else pct(back)),
        "คิดจากอะไร" to "เส้น EMA200 วันและสัปดาห์ กับ RSI เทียบนิสัยของตัวเอง ต้องครบ 6 สัปดาห์ถึงเปลี่ยน\nไม่ใช้คิดคะแนน"
    )
}

private fun dateOf(t: Long): String =
    java.text.SimpleDateFormat("d MMM yyyy", Locale.US).format(java.util.Date(t * 1000))

private fun axisLabel(t: Long, spanDays: Double): String {
    val f = when {
        spanDays < 150 -> "d MMM"
        spanDays < 1900 -> "MMM yy"
        else -> "yyyy"
    }
    return java.text.SimpleDateFormat(f, Locale.US).format(java.util.Date(t * 1000))
}

private fun px(x: Double): String = String.format(Locale.US, if (x >= 1000) "%,.0f" else "%.2f", x)

private fun vol(x: Double): String = when {
    x >= 1e9 -> String.format(Locale.US, "%.2fB", x / 1e9)
    x >= 1e6 -> String.format(Locale.US, "%.2fM", x / 1e6)
    x >= 1e3 -> String.format(Locale.US, "%.1fK", x / 1e3)
    else -> String.format(Locale.US, "%.0f", x)
}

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

/** Most candles kept on screen when the timeframe changes, so each timeframe shows its own candles. */
private const val TF_BARS = 150f

@Composable
internal fun ChartChip(label: String, on: Boolean, click: () -> Unit) {
    Text(
        label, fontSize = 13.sp, color = if (on) Tone.onMain else Tone.ink,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Tone.main else Tone.card)
            .border(1.dp, if (on) Tone.main else TAP_EDGE, RoundedCornerShape(50))
            .clickable { click() }.padding(horizontal = 14.dp, vertical = 6.dp)
    )
}

@Composable
fun ChartScreen(sym: String, title: String, onBack: () -> Unit) {
    var data by remember(sym) { mutableStateOf<ChartData?>(null) }
    var error by remember(sym) { mutableStateOf<String?>(null) }
    var tryNo by remember(sym) { mutableStateOf(0) }
    var tf by remember { mutableStateOf(0) }
    // selected range chip, or -1 after a timeframe change (the view then covers no preset range)
    var rangeIdx by remember { mutableStateOf(0) }
    var fibo by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    LaunchedEffect(sym, tryNo) {
        error = null
        try { data = ChartLoader.load(sym) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            error = "โหลดกราฟไม่สำเร็จ ตรวจอินเทอร์เน็ตแล้วลองใหม่"
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        AppButton(onBack) { Text("‹ กลับ") }
        val inZone = remember(data) { data?.let { DcaZone.now(it.w, it.wEma) } ?: false }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sym, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Tone.ink)
            if (inZone) DcaZoneTag(Modifier.padding(start = 8.dp))
        }
        Text(title, fontSize = 13.sp, color = Tone.muted)
        data?.stage?.let { s ->
            val color = STAGE_COLORS[s.now]
            NotesLabel("Stage ${s.now} · ${STAGE_NAMES[s.now]} · ${s.since} สัปดาห์" + (if (s.now == 1 || s.now == 3) " · รอยืนยัน" else ""), "$sym · Stage ${s.now}", stageNotes(s), color)
        }
        val d = data
        if (d == null) {
            if (error != null) {
                Text(error.orEmpty(), fontSize = 13.sp, color = Tone.red, modifier = Modifier.padding(top = 16.dp))
                AppButton({ tryNo++ }) { Text("ลองใหม่") }
            } else {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Tone.main) }
                Text("กำลังโหลดประวัติราคาทั้งหมด…", fontSize = 12.sp, color = Tone.muted)
            }
            return@Column
        }

        val cs = when (tf) { 0 -> d.d; 1 -> d.w; else -> d.m }
        val total = cs.size
        val weekLine = remember(d, tf) { if (tf == 1) d.wEma else cs.map { emaAt(d.w, d.wEma, it.t) } }
        val dayLine = remember(d, tf) { if (tf == 0) d.dEma else cs.map { emaAt(d.d, d.dEma, it.t) } }
        val zones = remember(d, tf) { if (tf == 2) emptyList() else DcaZone.on(cs, d.w, DcaZone.zones(d.w, d.wEma)) }
        val stages = remember(d, tf) { d.stage?.let { stageOf(cs, d.w, it.weeks, tf == 2) } }
        // candles on screen after a reset (double tap); set by the range and timeframe chips
        var home by remember(d) {
            val n = if (rangeIdx >= 0) PRESETS[tf][rangeIdx] else TF_BARS.toInt()
            mutableStateOf(minOf(n, maxOf(total, 1)).toFloat())
        }
        var count by remember(d) { mutableStateOf(home) }
        var right by remember(d) { mutableStateOf(total + home * 0.03f) }
        // true once pinched away from the range chip, so the chip stops claiming that range
        var zoomed by remember(d) { mutableStateOf(false) }
        var cross by remember(sym, tf) { mutableStateOf<Offset?>(null) }
        var cw by remember { mutableStateOf(0f) }
        val scope = rememberCoroutineScope()
        val flingJob = remember { arrayOfNulls<Job>(1) }
        val padRpx = with(LocalDensity.current) { PAD_R.toPx() }

        fun show(bars: Float, size: Int) {
            flingJob[0]?.cancel()
            home = bars.coerceAtMost(maxOf(size, 1).toFloat())
            count = home
            right = size + home * 0.03f
            zoomed = false
        }

        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TF", fontSize = 12.sp, color = Tone.muted, modifier = Modifier.width(34.dp))
            TF_LABELS.forEachIndexed { i, l -> ChartChip(l, tf == i) {
                if (tf != i) {
                    // keep the candle width like TradingView: a longer timeframe reaches further back
                    val size = when (i) { 0 -> d.d; 1 -> d.w; else -> d.m }.size
                    show(minOf(count, TF_BARS), size)
                    tf = i
                    rangeIdx = -1
                }
            } }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ช่วง", fontSize = 12.sp, color = Tone.muted, modifier = Modifier.width(34.dp))
            RANGE_LABELS.forEachIndexed { i, l -> ChartChip(l, rangeIdx == i && !zoomed) {
                show(PRESETS[tf][i].toFloat(), total)
                rangeIdx = i
            } }
            if (d.stage != null) ChartChip("Fibo", fibo) { fibo = !fibo }
        }
        if (total == 0) {
            Text("ไม่มีข้อมูลราคา", fontSize = 13.sp, color = Tone.muted, modifier = Modifier.padding(top = 16.dp))
            return@Column
        }

        val pwNow = cw - padRpx
        val idx = cross?.takeIf { pwNow > 0 }?.let {
            kotlin.math.floor(right - (pwNow - it.x) / (pwNow / count)).toInt().coerceIn(0, total - 1)
        } ?: (total - 1)
        val cur = cs[idx]
        val prevClose = if (idx > 0) cs[idx - 1].c else cur.o
        val chg = (cur.c / prevClose - 1) * 100
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text(
                dateOf(cur.t) + "  O " + px(cur.o) + "  H " + px(cur.h) + "  L " + px(cur.l) + "  C " + px(cur.c) +
                    "  " + String.format(Locale.US, "%+.2f%%", chg) + (if (cur.v > 0) "  Vol " + vol(cur.v) else ""),
                fontSize = 12.sp, color = if (cur.c >= prevClose) C_UP else C_DOWN, fontWeight = FontWeight.SemiBold
            )
            Row {
                Text("EMA200 สัปดาห์ " + (weekLine[idx]?.let { px(it) } ?: "–"), fontSize = 12.sp, color = C_WEEK, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("EMA200 วัน " + (dayLine[idx]?.let { px(it) } ?: "–"), fontSize = 12.sp, color = C_DAY, fontWeight = FontWeight.SemiBold)
            }
        }

        fun transform(pw: Float, cx0: Float, panX: Float, zoom: Float) {
            val cx = cx0.coerceIn(0f, pw)
            val oldCount = count
            val newCount = (oldCount / zoom).coerceIn(8f, maxOf(total.toFloat(), 8f) * 1.15f)
            val idxAtC = right - oldCount * (pw - cx) / pw
            val r = idxAtC + newCount * (pw - cx) / pw - panX * newCount / pw
            if (zoom != 1f) zoomed = true
            count = newCount
            right = r.coerceIn(minOf(newCount, total.toFloat()) * 0.3f, total + newCount * 0.15f)
        }
        fun goLatest() { right = total + count * 0.03f }

        Box(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(Tone.card)) {
            Canvas(
                Modifier.fillMaxSize().onSizeChanged { cw = it.width.toFloat() }
                    .pointerInput(d, tf, total) {
                        awaitEachGesture {
                            val pw = size.width - padRpx
                            flingJob[0]?.cancel()
                            val tracker = VelocityTracker()
                            var zoomAcc = 1f
                            var panAcc = Offset.Zero
                            var pastSlop = false
                            val slop = viewConfiguration.touchSlop
                            val down = awaitFirstDown(requireUnconsumed = false)
                            tracker.addPosition(down.uptimeMillis, down.position)
                            do {
                                val event = awaitPointerEvent()
                                val canceled = event.changes.any { it.isConsumed }
                                if (!canceled) {
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (!pastSlop) {
                                        zoomAcc *= zoomChange
                                        panAcc += panChange
                                        val cSize = event.calculateCentroidSize(useCurrent = false)
                                        if (abs(1 - zoomAcc) * cSize > slop || panAcc.getDistance() > slop) pastSlop = true
                                    }
                                    if (pastSlop) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        if (zoomChange != 1f || panChange != Offset.Zero) {
                                            cross = null
                                            transform(pw, centroid.x, panChange.x, zoomChange)
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        event.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                                    }
                                }
                            } while (!canceled && event.changes.any { it.pressed })
                            if (pastSlop) {
                                val vx = tracker.calculateVelocity().x
                                if (abs(vx) > 300f) {
                                    flingJob[0] = scope.launch {
                                        var last = 0f
                                        Animatable(0f).animateDecay(vx, exponentialDecay()) {
                                            transform(pw, pw / 2, value - last, 1f)
                                            last = value
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .pointerInput(d, tf, total) {
                        detectTapGestures(
                            onTap = { o -> cross = if (cross == null) o else null },
                            onDoubleTap = { show(home, total); cross = null }
                        )
                    }
                    .pointerInput(d, tf, total) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { o -> cross = o },
                            onDrag = { ch, _ -> cross = ch.position }
                        )
                    }
            ) {
                val padT = 8.dp.toPx()
                val band = if (stages == null) 0f else 16.dp.toPx()
                val padB = 20.dp.toPx() + band
                val w = size.width - padRpx
                val hAll = size.height - padT - padB
                val priceH = hAll * 0.80f
                val volTop = padT + hAll * 0.86f
                val volH = hAll * 0.14f
                val step = w / count
                fun x(i: Int) = w - (right - i - 0.5f) * step
                val first = kotlin.math.floor(right - count).toInt().coerceAtLeast(0)
                val last = (kotlin.math.ceil(right).toInt() - 1).coerceAtMost(total - 1)
                if (first > last) return@Canvas
                var lo = Double.MAX_VALUE
                var hi = -Double.MAX_VALUE
                var vmax = 0.0
                for (i in first..last) {
                    lo = minOf(lo, cs[i].l); hi = maxOf(hi, cs[i].h); vmax = maxOf(vmax, cs[i].v)
                    weekLine[i]?.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
                    dayLine[i]?.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
                }
                val span = (hi - lo).takeIf { it > 0 } ?: 1.0
                lo -= span * 0.05
                hi += span * 0.05
                fun y(v: Double) = (padT + (hi - v) / (hi - lo) * priceH).toFloat()

                val labelPaint = android.graphics.Paint().apply { color = 0xFFA9B6CC.toInt(); textSize = 10.sp.toPx(); isAntiAlias = true }
                val tagPaint = android.graphics.Paint().apply { color = 0xFF0F1B30.toInt(); textSize = 9.5f.sp.toPx(); isAntiAlias = true; isFakeBoldText = true }
                fun tag(text: String, cy: Float, bg: Color) {
                    val th = 16.dp.toPx()
                    val top = (cy - th / 2).coerceIn(0f, size.height - padB - th)
                    drawRoundRect(bg, Offset(w + 2.dp.toPx(), top), Size(padRpx - 4.dp.toPx(), th), CornerRadius(3.dp.toPx()))
                    drawIntoCanvas { it.nativeCanvas.drawText(text, w + 5.dp.toPx(), top + th / 2 + 3.5.dp.toPx(), tagPaint) }
                }

                for (g in 0..4) {
                    val v = lo + (hi - lo) * g / 4
                    drawLine(C_GRID, Offset(0f, y(v)), Offset(w, y(v)), 1.5f)
                    drawIntoCanvas { it.nativeCanvas.drawText(px(v), w + 6.dp.toPx(), y(v) + 4.dp.toPx(), labelPaint) }
                }
                val spanDays = (cs[last].t - cs[first].t) / 86400.0
                var shown = ""
                for (k in 0..3) {
                    val i = (right - count + count * k / 3f).toInt().coerceIn(0, total - 1)
                    val label = axisLabel(cs[i].t, spanDays)
                    if (label == shown) continue
                    shown = label
                    val tw = labelPaint.measureText(label)
                    val lx = (w * k / 3f - tw / 2).coerceIn(2f, w - tw - 2f)
                    drawIntoCanvas { it.nativeCanvas.drawText(label, lx, size.height - 5.dp.toPx(), labelPaint) }
                }

                // stage band between the volume and the dates
                if (stages != null) clipRect(0f, 0f, w, size.height) {
                    val top = size.height - padB + 2.dp.toPx()
                    val num = android.graphics.Paint().apply { color = 0xFF0F1B30.toInt(); textSize = 10.sp.toPx(); isAntiAlias = true; isFakeBoldText = true; textAlign = android.graphics.Paint.Align.CENTER }
                    var i = first
                    while (i <= last) {
                        var j = i
                        while (j < last && stages[j + 1] == stages[i]) j++
                        if (stages[i] > 0) {
                            val a = maxOf(x(i) - step / 2, 0f)
                            val b = minOf(x(j) + step / 2, w)
                            drawRoundRect(STAGE_COLORS[stages[i]], Offset(a, top), Size(maxOf(b - a - 1.5f, 1f), band - 2.dp.toPx()), CornerRadius(2.dp.toPx()))
                            if (b - a > 12.dp.toPx()) drawIntoCanvas { it.nativeCanvas.drawText("${stages[i]}", (a + b) / 2, top + band / 2 + 2.6.dp.toPx(), num) }
                        }
                        i = j + 1
                    }
                }
                clipRect(0f, 0f, w, size.height - padB) {
                    val bw = (step * 0.7f).coerceIn(1f, 40f)
                    for (i in first..last) {
                        val c = cs[i]
                        val col = if (c.c >= c.o) C_UP else C_DOWN
                        val xi = x(i)
                        if (vmax > 0 && c.v > 0) {
                            val vh = (c.v / vmax * volH).toFloat()
                            drawRect(col.copy(alpha = 0.35f), Offset(xi - bw / 2, volTop + volH - vh), Size(bw, vh))
                        }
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
                    // rings where weekly candles touch the weekly EMA200, smaller when many years are on screen
                    val far = spanDays > 3000
                    val ring = (if (far) 5.dp else 8.dp).toPx()
                    for (z in zones) {
                        if (z.last < first || z.first > last) continue
                        var top = Double.MAX_VALUE
                        var bot = -Double.MAX_VALUE
                        for (i in z) weekLine[i]?.let { top = minOf(top, it); bot = maxOf(bot, it) }
                        if (top > bot) continue
                        val rx = maxOf(ring, (x(z.last) - x(z.first)) / 2 + ring * 0.6f)
                        val ry = ring + (y(top) - y(bot)) / 2
                        val cx = (x(z.first) + x(z.last)) / 2
                        val cy = (y(top) + y(bot)) / 2
                        drawOval(Tone.green, Offset(cx - rx, cy - ry), Size(rx * 2, ry * 2), style = Stroke((if (far) 1.2.dp else 2.dp).toPx()))
                    }
                    if (fibo) d.stage?.let { s ->
                        val fp = android.graphics.Paint().apply { color = 0xFFD7A6FF.toInt(); textSize = 10.sp.toPx(); isAntiAlias = true }
                        for (f in FIBO) {
                            val v = s.high - (s.high - s.low) * f
                            if (v < lo || v > hi) continue
                            drawLine(C_FIBO, Offset(0f, y(v)), Offset(w, y(v)), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                            drawIntoCanvas { it.nativeCanvas.drawText(String.format(Locale.US, "%.0f%% · ", f * 100) + px(v), 4.dp.toPx(), y(v) - 3.dp.toPx(), fp) }
                        }
                    }
                    // last price: dashed line across the plot
                    val lastC = cs[total - 1]
                    val lastCol = if (lastC.c >= (if (total > 1) cs[total - 2].c else lastC.o)) C_UP else C_DOWN
                    val ly = y(lastC.c).coerceIn(padT, padT + priceH)
                    drawLine(lastCol, Offset(0f, ly), Offset(w, ly), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                }
                // tags on the price axis: EMA lines at the right edge of the view, then the last price
                val lastC = cs[total - 1]
                val lastCol = if (lastC.c >= (if (total > 1) cs[total - 2].c else lastC.o)) C_UP else C_DOWN
                val tags = listOfNotNull(
                    weekLine[last]?.let { Triple("W " + px(it), y(it), C_WEEK) },
                    dayLine[last]?.let { Triple("D " + px(it), y(it), C_DAY) },
                    Triple(px(lastC.c), y(lastC.c).coerceIn(padT, padT + priceH), lastCol)
                ).sortedBy { it.second }
                // Close values would cover each other: push tags down until they fit, then back up from the bottom edge.
                val gap = 17.dp.toPx()
                val at = tags.map { it.second }.toFloatArray()
                for (k in 1 until at.size) at[k] = maxOf(at[k], at[k - 1] + gap)
                val floor = size.height - padB - gap / 2
                for (k in at.indices.reversed()) at[k] = minOf(at[k], if (k == at.lastIndex) floor else at[k + 1] - gap)
                tags.forEachIndexed { k, t -> tag(t.first, at[k], t.third) }

                cross?.let { cp ->
                    val ci = kotlin.math.floor(right - (w - cp.x) / step).toInt().coerceIn(0, total - 1)
                    val cxp = x(ci).coerceIn(0f, w)
                    val cyp = cp.y.coerceIn(padT, padT + hAll)
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    drawLine(Tone.muted, Offset(cxp, 0f), Offset(cxp, size.height - padB), 1.5f, pathEffect = dash)
                    drawLine(Tone.muted, Offset(0f, cyp), Offset(w, cyp), 1.5f, pathEffect = dash)
                    val price = hi - (cyp - padT) / priceH * (hi - lo)
                    tag(px(price), cyp, C_TAG)
                    val dl = dateOf(cs[ci].t)
                    val tw = tagPaint.measureText(dl) + 10.dp.toPx()
                    val dx = (cxp - tw / 2).coerceIn(0f, w - tw)
                    drawRoundRect(C_TAG, Offset(dx, size.height - 18.dp.toPx()), Size(tw, 16.dp.toPx()), CornerRadius(3.dp.toPx()))
                    drawIntoCanvas { it.nativeCanvas.drawText(dl, dx + 5.dp.toPx(), size.height - 6.dp.toPx(), tagPaint) }
                }
            }
            if (right < total - 1f) {
                Text(
                    "»", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Tone.ink,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = PAD_R + 8.dp, bottom = 28.dp)
                        .clip(RoundedCornerShape(50)).background(Tone.raised).border(1.dp, TAP_EDGE, RoundedCornerShape(50)).clickable { goLatest() }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        InfoButton("วิธีใช้กราฟ", listOf(
            "เลื่อนและซูม" to "ลากเพื่อเลื่อน · ถ่างหรือหุบสองนิ้วเพื่อซูม · แตะสองครั้งเพื่อรีเซ็ต · » กลับแท่งล่าสุด",
            "ดูราคาแต่ละวัน" to "กดค้างแล้วลาก",
            "เส้น" to "น้ำเงิน W = EMA200 สัปดาห์ · ส้ม D = EMA200 วัน",
            "วงเขียว = DCA Zone" to "แท่งสัปดาห์แตะเส้น EMA200 สัปดาห์ ใช้ดูจังหวะทยอยซื้อ\nแตะแล้วลงต่อก็มี ควรดูความถูกแพงและพื้นฐานด้วย",
            "แถบสี Stage" to "1 สร้างฐาน · 2 ขาขึ้น · 3 เริ่มอ่อนแรง · 4 ขาลง\nแตะป้าย Stage เพื่อดูรายละเอียด\nช่วงล่าสุดอาจถูกแก้ทีหลัง เช่น 3 กลับเป็น 2 ถ้าแค่พักตัว อดีตจึงดูแม่นกว่าตอนใช้จริง",
            "Fibo" to "เส้นม่วง 38 / 50 / 62% ของขาขึ้นรอบใหญ่ใน 5 ปี ใช้ดูระดับราคาเท่านั้น ราคาหยุดแถวนี้บ่อยกว่าจุดอื่นแค่เล็กน้อย",
            "ข้อมูล" to "Yahoo Finance"
        ), Modifier.padding(top = 8.dp))
    }
}
