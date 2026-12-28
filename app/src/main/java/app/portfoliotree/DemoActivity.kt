package app.portfoliotree

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

private val demoNavy = Color(0xFF162A42)
private val demoBackground = Color(0xFFF2F5F7)

private val groupColors = mapOf(
    DemoGroup.GROWTH to Color(0xFF245AB8), DemoGroup.CORE to Color(0xFF087E88),
    DemoGroup.DEFENSIVE to Color(0xFF23704E), DemoGroup.BONDS to Color(0xFF6B4BA8),
    DemoGroup.CASH to Color(0xFF6B7280), DemoGroup.GOLD to Color(0xFFAA7515),
    DemoGroup.BITCOIN to Color(0xFFBD562B), DemoGroup.CYCLICAL to Color(0xFF5C7A29),
    DemoGroup.DIVIDEND to Color(0xFFB0457A),
    DemoGroup.CUSTOM_ETF to Color(0xFF0F766E), DemoGroup.CUSTOM_STOCK to Color(0xFF9A3412)
)

class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lightEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = demoNavy, background = demoBackground, surface = demoBackground)) {
                Surface(Modifier.fillMaxSize(), color = demoBackground) {
                    DemoScreen(this@DemoActivity)
                }
            }
        }
    }
}

@Composable
private fun DemoScreen(activity: DemoActivity) {
    val lifecycle = activity.lifecycle
    val resume = remember { DemoStore.selection(activity) }
    var months by rememberSaveable { mutableIntStateOf(3) }
    var picked by rememberSaveable { mutableStateOf(resume?.mode) }
    var style by rememberSaveable { mutableStateOf(resume?.style ?: DemoStyle.ETF) }
    var group by rememberSaveable { mutableStateOf<DemoGroup?>(null) }
    var amount by rememberSaveable { mutableStateOf(DemoStore.draftAmount(activity)) }
    var showSignals by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var scan by remember { mutableStateOf(FundStore.load(activity)) }
    var scanBusy by remember { mutableStateOf(false) }
    var scanStatus by remember { mutableStateOf<String?>(null) }
    var regime by remember { mutableStateOf<DemoRegime?>(null) }
    val weekly = FundStore.weekly(activity)
    val mode = picked ?: regime?.mode ?: DemoMode.HYBRID
    var run by remember(mode, style) { mutableStateOf(DemoStore.load(activity, mode, style)) }
    val previousRuns = remember(mode, style) {
        when (style) {
            DemoStyle.STOCKS -> DemoStore.loadPreviousStockRuns(activity, mode)
            DemoStyle.ETF -> DemoStore.loadPreviousEtfRuns(activity, mode)
            else -> emptyList()
        }
    }
    var showPreviousRun by rememberSaveable(mode, style) {
        mutableStateOf(run == null && resume == DemoSelection(mode, style) && previousRuns.isNotEmpty())
    }
    var finished by remember(mode, style) { mutableStateOf(DemoStore.history(activity, mode, style)) }
    var showFinished by rememberSaveable(mode, style) { mutableStateOf(false) }
    var asking by remember(mode, style) { mutableStateOf<String?>(null) }
    var actionMessage by remember(mode, style) { mutableStateOf<String?>(null) }

    LaunchedEffect(lifecycle) {
        var hasResumed = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (hasResumed) refresh++
            hasResumed = true
            while (true) {
                delay(5 * 60_000L)
                refresh++
            }
        }
    }
    LaunchedEffect(refresh) { regime = DemoMarket.regime() }
    LaunchedEffect(refresh) {
        val stored = FundStore.load(activity)
        if (stored != null) scan = stored
        if (stored.needsRefresh()) {
            scanBusy = true
            try {
                scanStatus = FundScanner.scan(activity) { scanStatus = it }
                scan = FundStore.load(activity) ?: scan
            } finally {
                scanBusy = false
            }
        }
    }

    val portfolios = remember(style, scan, weekly) {
        DemoMode.entries.associateWith { demoPortfolio(it, style, scan, weekly) }
    }
    val portfolio = portfolios.getValue(mode)
    val shownPreviousRuns = if (showPreviousRun) previousRuns else emptyList()
    val symbols = remember(portfolios, run, shownPreviousRuns) {
        (portfolios.values.flatMap { it.holdings } + run?.holdings.orEmpty() + shownPreviousRuns.flatMap { it.holdings })
            .map { it.symbol }.filterNot { it == DEMO_CASH }.distinct().sorted()
    }
    var prices by remember(symbols) { mutableStateOf<DemoPrices?>(null) }
    var priceBusy by remember { mutableStateOf(true) }
    LaunchedEffect(symbols, refresh) {
        priceBusy = true
        try {
            prices = DemoMarket.prices(symbols)
        } finally {
            priceBusy = false
        }
    }

    val results = remember(prices, portfolios, months) {
        val cutoff = DemoMarket.completedDay()
        val end = prices?.charts?.get("VOO")?.closes?.keys?.lastOrNull { it <= cutoff && it >= cutoff.minusDays(7) }
        if (end == null) emptyMap() else portfolios.mapValues { (_, p) ->
            demoHistorical(p, requireNotNull(prices), months, end).takeIf { p.unfilled.isEmpty() }
        }
    }
    val selectedPeriod = results[mode]
    val now = DemoMarket.today()
    val latestPrices = prices
    val currentRun = run
    val live = if (currentRun == null || latestPrices == null) null else currentRun.change(latestPrices, now)
    val baseline = portfolio.holdings.map { it.symbol }.distinct().mapNotNull { symbol ->
        latestPrices?.mark(symbol, now, historical = false)?.let { symbol to it }
    }.toMap()
    val canStart = !priceBusy && portfolio.unfilled.isEmpty() &&
        portfolio.holdings.isNotEmpty() && portfolio.holdings.all { it.symbol in baseline }
    val amountValue = amount.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    val capital = currentRun?.capitalThb
    val displayedHoldings = currentRun?.holdings ?: portfolio.holdings
    val allocationAmount = if (currentRun == null) amountValue else capital
    val summaryGroup = displayedHoldings.groupBy { it.group }.mapValues { (_, positions) -> positions.sumOf { it.weight } }
    val filtered = displayedHoldings.filter { group == null || it.group == group }
        .sortedWith(compareBy<DemoHolding> { it.group }.thenBy { it.sector }.thenByDescending { it.score ?: -1.0 })

    if (asking == "restart" && currentRun != null) {
        val money = amountValue ?: capital
        ConfirmDialog(
            "เริ่มเดโมใหม่?",
            "เก็บผลรอบนี้${live?.let { " (${pctText(it * 100)})" }.orEmpty()} ไว้ในประวัติ แล้วจัดพอร์ตใหม่ตามคะแนนล่าสุด เริ่มนับจาก 0%" +
                money?.let { "\nเงินต้น ${demoBaht(it)}" }.orEmpty(),
            "เริ่มใหม่", danger = false, onClose = { asking = null }
        ) {
            val next = DemoRun(System.currentTimeMillis(), portfolio.holdings, baseline, money)
            if (DemoStore.restart(activity, mode, style, currentRun.started, live, next)) {
                run = next
                picked = mode
                finished = DemoStore.history(activity, mode, style)
                actionMessage = null
            } else actionMessage = "เริ่มใหม่ไม่ได้ กรุณาลองอีกครั้ง"
        }
    }
    if (asking == "delete" && currentRun != null) {
        ConfirmDialog(
            "ลบเดโมนี้?", "ผลรอบนี้จะหายถาวร ไม่เก็บในประวัติ เดโมโหมดและแบบอื่นไม่ถูกแตะ",
            "ลบ", danger = true, onClose = { asking = null }
        ) {
            if (DemoStore.delete(activity, mode, style, currentRun.started)) {
                run = null
                picked = mode
                actionMessage = null
            } else actionMessage = "ลบไม่ได้ กรุณาลองอีกครั้ง"
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().systemBarsPadding(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppButton(onClick = { activity.finish() }) { Text("‹ กลับ") }
                Text("เดโมเทรด", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                AppButton(onClick = { refresh++ }) { Text(if (priceBusy) "กำลังโหลด" else "รีเฟรช") }
            }
            val market = regime
            val recommendation = when {
                market == null -> "กำลังประเมินสภาพตลาด"
                market.mode == null && market.candidate != null -> "Auto กำลังรอยืนยัน 2 วันปิดตลาด"
                market.mode == null -> "Auto รอข้อมูลตลาดครบ"
                else -> "Auto แนะนำ ${market.mode.label}"
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(recommendation, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    market?.date?.let { Text("ข้อมูลเมื่อ $it", style = MaterialTheme.typography.bodySmall) }
                    if (market?.candidate != null && market.mode != null && market.candidate != market.mode) {
                        Text("สัญญาณล่าสุด ${market.candidate.label} · รอยืนยันอีกวันปิดตลาด", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!market?.readings.isNullOrEmpty()) {
                        AppButton(onClick = { showSignals = !showSignals }) {
                            Text(if (showSignals) "ซ่อนสัญญาณตลาด" else "ดูสัญญาณตลาด 4 ข้อ")
                        }
                        if (showSignals) market?.readings?.forEach {
                            Text("${it.detail} · ${it.signal.label}", modifier = Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                value = amount, onValueChange = { value ->
                    if (value.length <= 18 && value.all { it in '0'..'9' || it == '.' || it == ',' } &&
                        value.count { it == '.' } <= 1) {
                        amount = value
                        DemoStore.saveDraftAmount(activity, amount)
                    }
                }, label = { Text(if (capital == null) "เงินลงทุนเดโม (บาท)" else "เงินสำหรับดูผลย้อนหลัง (บาท)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Text("ผลย้อนหลัง", modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (period in listOf(3, 6, 12)) {
                    FilterChip(selected = months == period, onClick = { months = period }, label = { Text("$period เดือน") })
                }
            }
            Text("ถ้าถือพอร์ตวันนี้มาตลอด · รวมปันผล", style = MaterialTheme.typography.bodySmall)
            selectedPeriod?.let { Text("${it.from} ถึง ${it.to}", style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (alternative in DemoMode.entries) {
                    val result = results[alternative]?.value
                    Surface(
                        border = BorderStroke(if (mode == alternative) 2.dp else 1.dp, if (mode == alternative) demoNavy else TAP_EDGE),
                        modifier = Modifier.weight(1f).clickable {
                            picked = alternative
                            group = null
                            DemoStore.rememberRun(activity, alternative, style)
                        },
                        shape = MaterialTheme.shapes.medium,
                        color = if (mode == alternative) MaterialTheme.colorScheme.primaryContainer else Color.White
                    ) {
                        Column(Modifier.padding(horizontal = 7.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(alternative.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            if (result != null) {
                                DemoValue(result)
                                results[alternative]?.dividend?.let { Text("ปันผล ${pctText(it * 100)}", style = MaterialTheme.typography.labelSmall) }
                                if (amountValue != null) {
                                    Text(signedDemoBaht(result * amountValue), style = MaterialTheme.typography.bodySmall)
                                }
                            } else Text(if (priceBusy) "กำลังโหลด" else "ข้อมูลไม่ครบ", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (picked != null) {
                AppButton(onClick = { picked = null; group = null }) { Text("เลือกโหมดตาม Auto") }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DemoStyle.entries.forEach { kind ->
                    FilterChip(
                        selected = kind == style, onClick = {
                            style = kind
                            group = null
                            DemoStore.rememberRun(activity, mode, kind)
                        },
                        label = { Text(kind.label) }
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("พอร์ต ${mode.label}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(styleLine(style), style = MaterialTheme.typography.bodySmall)
                }
                InfoButton("กติกา", styleRules(style) + commonRules +
                    if (portfolio.belowScore.isEmpty()) emptyList() else listOf("ไม่ถือตอนนี้" to portfolio.belowScore.joinToString()))
            }
            if (scanBusy) Text(scanStatus ?: "กำลังโหลดคะแนนสินทรัพย์", style = MaterialTheme.typography.bodySmall)
            else if (scan == null && scanStatus != null) Text(scanStatus.orEmpty(), style = MaterialTheme.typography.bodySmall)
            if (currentRun == null && portfolio.unfilled.isNotEmpty()) {
                Text("ยังมีคะแนนหุ้นไม่ครบในกลุ่ม ${portfolio.unfilled.joinToString()}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (portfolio.belowScore.isNotEmpty()) {
                Text("คะแนนไม่ถึงเกณฑ์ ${portfolio.belowScore.size} รายการ",
                    style = MaterialTheme.typography.bodySmall)
            }
            DemoDonut(summaryGroup, group) { selected -> group = if (group == selected) null else selected }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (currentRun == null) {
                        Button(
                            onClick = {
                                val newRun = DemoRun(System.currentTimeMillis(), portfolio.holdings, baseline, amountValue)
                                if (DemoStore.start(activity, mode, style, newRun)) {
                                    run = newRun
                                    picked = mode
                                    actionMessage = null
                                } else actionMessage = "บันทึกเดโมไม่ได้ กรุณาลองอีกครั้ง"
                            }, enabled = canStart, modifier = Modifier.fillMaxWidth()
                        ) { Text("เริ่มเดโม ${mode.label}") }
                        val message = when {
                            priceBusy -> "กำลังโหลดราคาเริ่มต้น"
                            portfolio.unfilled.isNotEmpty() -> "รอคะแนนหุ้นครบก่อนเริ่มเดโม"
                            !canStart -> "ราคาเริ่มต้นหรืออัตราแลกเปลี่ยนยังไม่ครบ ลองรีเฟรช"
                            else -> "เริ่มใหม่หรือลบได้ทุกเมื่อ"
                        }
                        Text(message, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("ผลตั้งแต่เริ่มเดโม", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        val began = Instant.ofEpochMilli(currentRun.started).atZone(ZoneId.systemDefault())
                        Text("เริ่ม ${began.format(DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm"))} · ${mode.label} · ${style.label}",
                            style = MaterialTheme.typography.bodySmall)
                        if (live == null) Text(if (priceBusy) "กำลังอัปเดตราคา" else "ราคาอัปเดตไม่ครบ", style = MaterialTheme.typography.bodySmall)
                        else {
                            DemoValue(live)
                            latestPrices?.let { Text("ในนี้เป็นปันผล ${pctText(currentRun.dividendChange(it, now) * 100)}", style = MaterialTheme.typography.bodySmall) }
                        }
                        if (capital != null) {
                            Text("เงินต้นเดโม ${demoBaht(capital)}", style = MaterialTheme.typography.bodySmall)
                            if (live != null) {
                                Text("กำไร/ขาดทุนสมมติ ${signedDemoBaht(live * capital)}")
                                Text("มูลค่าพอร์ตสมมติ ${demoBaht(capital * (1.0 + live))}", style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            Text("กรอกเงินลงทุนด้านบนเพื่อเพิ่มเงินต้นให้เดโมนี้", style = MaterialTheme.typography.bodySmall)
                            if (amountValue != null) {
                                AppButton(onClick = {
                                    if (DemoStore.saveCapital(activity, mode, style, currentRun.started, amountValue)) {
                                        run = currentRun.copy(capitalThb = amountValue)
                                        actionMessage = null
                                    } else actionMessage = "บันทึกเงินต้นไม่ได้ กรุณาลองอีกครั้ง"
                                }) {
                                    Text("บันทึกเงินต้นเดโม")
                                }
                            }
                        }
                    }
                    if (currentRun != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton(onClick = { asking = "restart" }, enabled = canStart) { Text("↻ เริ่มใหม่") }
                            AppButton(onClick = { asking = "delete" }, danger = true) { Text("ลบเดโมนี้") }
                        }
                    }
                    if (finished.isNotEmpty()) {
                        AppButton(onClick = { showFinished = !showFinished }) {
                            Text("ประวัติรอบเก่า (${finished.size}) " + if (showFinished) "▴" else "▾")
                        }
                        if (showFinished) finished.forEach { old ->
                            val day = DateTimeFormatter.ofPattern("dd/MM/uu")
                            fun date(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(day)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("${date(old.run.started)} – ${date(old.ended)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                if (old.result == null) Text("ไม่มีราคาตอนจบ", style = MaterialTheme.typography.bodySmall) else DemoValue(old.result)
                            }
                        }
                    }
                    if (previousRuns.isNotEmpty()) {
                        AppButton(onClick = { showPreviousRun = !showPreviousRun }) {
                            Text(if (showPreviousRun) "ซ่อนเดโมก่อนอัปเดต" else "ดูเดโมก่อนอัปเดต")
                        }
                        shownPreviousRuns.forEach { prior ->
                            val began = Instant.ofEpochMilli(prior.started).atZone(ZoneId.systemDefault())
                            Text("เริ่ม ${began.format(DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm"))}",
                                style = MaterialTheme.typography.bodySmall)
                            val priorResult = latestPrices?.let { prior.change(it, now) }
                            if (priorResult == null) Text(if (priceBusy) "กำลังอัปเดตราคา" else "ราคาอัปเดตไม่ครบ")
                            else {
                                DemoValue(priorResult)
                                val priorCapital = prior.capitalThb ?: amountValue
                                if (priorCapital != null) Text("กำไร/ขาดทุนสมมติ ${signedDemoBaht(priorResult * priorCapital)}")
                            }
                            prior.holdings.forEach { holding ->
                                val change = latestPrices?.let { prior.holdingChange(holding.symbol, it, now) }
                                DemoHoldingRow(holding, prior.capitalThb ?: amountValue, change)
                            }
                        }
                    }
                    actionMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(group?.label ?: if (currentRun == null) "สินทรัพย์ในพอร์ต" else "สินทรัพย์ที่ถือในเดโม",
                    Modifier.weight(1f), fontWeight = FontWeight.Bold)
                if (group != null) AppButton(onClick = { group = null }) { Text("ดูทั้งหมด") }
            }
        }
        items(filtered) { holding ->
            val change = latestPrices?.let { currentRun?.holdingChange(holding.symbol, it, now) }
            DemoHoldingRow(holding, allocationAmount, change)
        }
        item {
            Text("รวมปันผล · ไม่รวมค่าธรรมเนียมและภาษี",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** What a portfolio holds, in one line; the full rules sit behind the button next to it. */
private fun styleLine(style: DemoStyle): String = when (style) {
    DemoStyle.ETF -> "ETF คะแนน 50+ · คะแนนสูงถือมาก"
    DemoStyle.STOCKS -> "หุ้นท็อป 3 ต่อกลุ่ม · คะแนน 70+"
    DemoStyle.DIV_ETF -> "กองปันผล คะแนน 50+"
    DemoStyle.DIV_STOCKS -> "หุ้นปันผลสูงสุด 10 ตัว · คะแนน 70+"
    DemoStyle.CUSTOM -> "ตัวที่คุณเลือกเองในหน้าสแกน"
}

private fun styleRules(style: DemoStyle): List<Pair<String, String>> = when (style) {
    DemoStyle.ETF -> listOf("เลือกอะไร" to "ETF ที่คะแนน 50 ขึ้นไป ยิ่งสูงยิ่งถือมาก")
    DemoStyle.STOCKS -> listOf(
        "สหรัฐฯ" to "หุ้นท็อป 3 ต่อกลุ่ม คะแนนรวม 70+ และพื้นฐาน 50+ พื้นฐานสูงถือมากกว่า",
        "นอกสหรัฐฯ" to "ETF ประเทศที่คะแนนสูงสุด กลุ่มละ 1 กอง ถ้ายังไม่มีคะแนนใช้ VEA หรือ VWO"
    )
    DemoStyle.DIV_ETF -> listOf(
        "เลือกอะไร" to "SCHD, VYMI, GPIQ, VNQ เฉพาะคะแนน 50+ กองละไม่เกิน 30% (VNQ ไม่เกิน 10%)",
        "ทองและบิตคอยน์" to "ทองผ่าน IAUI 7/9/12% ขั้นต่ำ 3% ไม่มีบิตคอยน์"
    )
    DemoStyle.DIV_STOCKS -> listOf(
        "เลือกอะไร" to "หุ้นสหรัฐฯ สูงสุด 10 ตัวจากกอง SCHD VYM VIG HDV VNQ คะแนนรวม 70+ พื้นฐาน 50+ (REIT 40+)",
        "ส่วนที่เหลือ" to "GPIQ และ VYMI อย่างละไม่เกิน 15/12/8% ทองผ่าน IAUI"
    )
    DemoStyle.CUSTOM -> listOf(
        "เลือกอะไร" to "หุ้นและ ETF ในหมวดที่เลือกเองของหน้าสแกน",
        "น้ำหนัก" to "ETF คะแนน 50+ ไม่เกิน 30% ต่อกอง · หุ้นคะแนน 70+ พื้นฐาน 50+ ไม่เกิน 10/7.5/5%",
        "เปลี่ยนรายการแล้ว" to "กด \"เริ่มใหม่\" เพื่อจัดพอร์ตใหม่"
    )
}

private val commonRules = listOf(
    "ที่เหลือ" to "ส่วนที่ไม่มีตัวผ่านเกณฑ์ไปอยู่ในพันธบัตร (BND) และเงินสด",
    "ผลตอบแทน" to "คิดเป็น USD รวมค่าเงินและปันผล (รับเป็นเงินสด ไม่ลงทุนซ้ำ) เงินสดไม่คิดดอกเบี้ย ไม่รวมค่าธรรมเนียมและภาษี"
)

@Composable
private fun DemoValue(change: Double) {
    val color = if (change < 0.0) Color(0xFF9A3029) else Color(0xFF1C684B)
    Text(pctText(change * 100), color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun DemoDonut(shares: Map<DemoGroup, Double>, selected: DemoGroup?, onPick: (DemoGroup) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(0.85f).height(140.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(124.dp).pointerInput(shares, selected) {
                detectTapGestures { point ->
                    val dx = (point.x - size.width / 2f).toDouble()
                    val dy = (point.y - size.height / 2f).toDouble()
                    val distance = hypot(dx, dy)
                    val radius = size.width / 2f
                    if (distance in (radius - 22.dp.toPx()).toDouble()..radius.toDouble()) {
                        val angle = (Math.toDegrees(atan2(dy, dx)) + 450) % 360
                        var edge = 0.0
                        for (group in DemoGroup.entries) {
                            edge += (shares[group] ?: 0.0) * 360
                            if (angle < edge) {
                                onPick(group)
                                break
                            }
                        }
                    }
                }
            }) {
                val width = 22.dp.toPx()
                val diameter = size.minDimension - width
                var start = -90f
                for (group in DemoGroup.entries) {
                    val sweep = ((shares[group] ?: 0.0) * 360).toFloat()
                    if (sweep <= 0f) continue
                    val color = groupColors.getValue(group)
                    drawArc(color.copy(alpha = if (selected == null || selected == group) 1f else 0.25f),
                        start, sweep, useCenter = false, topLeft = Offset(width / 2, width / 2),
                        size = Size(diameter, diameter), style = Stroke(width = width))
                    start += sweep
                }
            }
            Text(if (selected == null) "100%" else "${fmtDemoNumber((shares[selected] ?: 0.0) * 100)}%",
                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1.15f)) {
            for (group in DemoGroup.entries) {
                val share = shares[group] ?: continue
                val background = if (selected == group) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).background(background, MaterialTheme.shapes.small)
                    .border(1.dp, TAP_EDGE.copy(alpha = 0.6f), MaterialTheme.shapes.small).clickable { onPick(group) }
                    .padding(horizontal = 7.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(groupColors.getValue(group), CircleShape))
                    Text(group.label, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.labelSmall)
                    Text("${fmtDemoNumber(share * 100)}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun demoBaht(value: Double): String =
    NumberFormat.getNumberInstance(Locale("th", "TH")).apply { maximumFractionDigits = 2 }.format(value) + " บาท"

private fun signedDemoBaht(value: Double): String = (if (value < 0) "−" else "+") + demoBaht(abs(value))

@Composable
private fun DemoHoldingRow(holding: DemoHolding, amount: Double?, change: Double?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(holding.symbol, fontWeight = FontWeight.SemiBold)
            Text(listOf(holding.name, holding.sector).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
            Text("${fmtDemoNumber(holding.weight * 100)}%", fontWeight = FontWeight.SemiBold)
            if (amount != null) Text(demoBaht(holding.weight * amount), style = MaterialTheme.typography.bodySmall)
            if (change != null) {
                val percent = (if (change < 0) "−" else "+") + fmtDemoNumber(abs(change) * 100) + "%"
                val profit = amount?.let { " · ${signedDemoBaht(holding.weight * it * change)}" }.orEmpty()
                Text(percent + profit, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
