package app.portfoliotree

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.FilledTonalButton
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------- helpers

/** Formats an amount stored in USD, in the display currency (USD or THB). */
fun usd(x: Double): String =
    if (Fmt.cur == "THB" && Fmt.fx > 0) String.format(Locale.US, "฿%,.2f", x * Fmt.fx) else String.format(Locale.US, "\$%,.2f", x)
fun usd0(x: Double): String =
    if (Fmt.cur == "THB" && Fmt.fx > 0) String.format(Locale.US, "฿%,.0f", x * Fmt.fx) else String.format(Locale.US, "\$%,.0f", x)
fun usd4(x: Double): String =
    if (Fmt.cur == "THB" && Fmt.fx > 0) String.format(Locale.US, "฿%.4f", x * Fmt.fx) else String.format(Locale.US, "\$%.4f", x)
fun trimNum(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else String.format(Locale.US, "%.1f", x)
fun compact(v: Double, thb: Boolean): String {
    val sym = if (thb) "฿" else "\$"
    return sym + when {
        v >= 1_000_000 -> trimNum(v / 1_000_000) + "M"
        v >= 1_000 -> trimNum(v / 1_000) + "K"
        else -> trimNum(v)
    }
}

enum class AmtKind { UNITS, USD, THB }
fun pctText(p: Double): String = (if (p >= 0) "+" else "−") + String.format(Locale.US, "%.2f%%", Math.abs(p))
fun thDate(d: String): String = try {
    LocalDate.parse(d).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale("th")))
} catch (e: Exception) { d }
fun num(t: String): Double? = t.replace(",", "").trim().toDoubleOrNull()

// ---------------------------------------------------------------- state

sealed interface Sheet {
    data class Goal(val first: Boolean) : Sheet
    data object Search : Sheet
    data class Add(val hit: SearchHit) : Sheet
    data class Branch(val sym: String) : Sheet
    data class FruitSheet(val id: String) : Sheet
    data class Buy(val sym: String?) : Sheet
    data class Sell(val sym: String?) : Sheet
    data object History : Sheet
    data object Settings : Sheet
}

class PTViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext

    var state by mutableStateOf(Store.update(ctx) { it })
    var busy by mutableStateOf(false)
    var msg by mutableStateOf<String?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    var waterKey by mutableIntStateOf(0)
    var focusTree by mutableIntStateOf(-1)

    init {
        if (state.goal <= 0) sheet = Sheet.Goal(true)
    }

    fun reload() { state = Store.update(ctx) { it } }

    private fun change(f: (AppState) -> AppState) {
        state = Store.update(ctx, f)
        viewModelScope.launch { TreeWidget.update(ctx) }
    }

    fun refresh(maxAgeMs: Long) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            val e = Sync.refresh(ctx, maxAgeMs)
            state = Store.update(ctx) { it }
            if (e != null) msg = e
            busy = false
            TreeWidget.update(ctx)
        }
    }

    fun setGoal(g: Double, cur: String) { change { it.copy(goal = g, goalCur = cur) } }

    fun setCurrency(cur: String) {
        if (cur == "THB" && state.fx <= 0.0) {
            viewModelScope.launch {
                busy = true
                val e = Sync.fetchFx(ctx, state.apiKey)
                state = Store.update(ctx) { it }
                if (state.fx > 0.0) change { it.copy(currency = "THB") } else msg = e ?: "ดึงอัตราแลกเปลี่ยนไม่ได้ ตั้งอัตราเองในหน้าตั้งค่า"
                busy = false
            }
        } else {
            change { it.copy(currency = cur) }
        }
    }

    fun fetchFx() {
        viewModelScope.launch {
            busy = true
            val e = Sync.fetchFx(ctx, state.apiKey)
            state = Store.update(ctx) { it }
            msg = e ?: "อัปเดตอัตราแลกเปลี่ยนแล้ว"
            busy = false
        }
    }

    fun setFxManual(r: Double) {
        change { it.copy(fx = r, fxManual = true, fxFetchedAt = System.currentTimeMillis()) }
        msg = "ตั้งอัตรา 1 USD = " + String.format(Locale.US, "%.2f", r) + " THB แล้ว"
    }
    fun setKey(k: String) { change { it.copy(apiKey = k.trim()) } }

    fun addHolding(hit: SearchHit, value: Double, kind: AmtKind, existing: Boolean) {
        viewModelScope.launch {
            if (busy) return@launch
            val key = state.apiKey
            busy = true
            val err = Sync.fetchSymbol(ctx, hit.symbol, key)
            val q = Store.load(ctx).quotes[hit.symbol]
            if (q == null || q.price <= 0.0) {
                msg = err ?: "ดึงราคาไม่ได้"
                busy = false
                return@launch
            }
            var fx = Store.load(ctx).fx
            val thai = Logic.isThai(hit.symbol)
            if ((kind == AmtKind.THB || thai) && fx <= 0.0) {
                Sync.fetchFx(ctx, key)
                fx = Store.load(ctx).fx
            }
            val pUsd = if (thai) (if (fx > 0.0) q.price / fx else 0.0) else q.price
            val units = when (kind) {
                AmtKind.UNITS -> value
                AmtKind.USD -> if (pUsd > 0.0) value / pUsd else 0.0
                AmtKind.THB -> if (fx > 0.0 && pUsd > 0.0) value / fx / pUsd else 0.0
            }
            if (units <= 0.0) {
                msg = if (kind == AmtKind.THB) "ยังไม่มีอัตราแลกเปลี่ยน ตั้งอัตราในหน้าตั้งค่าก่อน" else "คำนวณจำนวนหน่วยไม่ได้"
                busy = false
                return@launch
            }
            val today = Logic.today()
            val counts = state.holdings.groupingBy { it.tree }.eachCount()
            var tr = 0
            while ((counts[tr] ?: 0) >= 8) tr++
            val had = state.holdings.any { it.symbol == hit.symbol }
            change { s ->
                if (s.holdings.any { it.symbol == hit.symbol }) {
                    s.copy(
                        holdings = s.holdings.map { if (it.symbol == hit.symbol) it.copy(units = it.units + units) else it },
                        peak = s.peak + units * pUsd
                    )
                } else {
                    s.copy(
                        holdings = s.holdings + Holding(hit.symbol, hit.name, units, 0, today, existing, 0.0, today, tr),
                        peak = s.peak + units * pUsd
                    )
                }
            }
            sheet = null
            if (!had) focusTree = tr
            val u = String.format(Locale.US, "%.4f", units)
            msg = if (err != null) "เพิ่มแล้ว ($u หน่วย) แต่ดึงปันผลไม่สำเร็จ: $err" else "${hit.symbol} งอกเป็นกิ่งใหม่แล้ว ($u หน่วย)" + (if (tr > 0 && !had) " · ต้นที่ ${tr + 1}" else "")
            busy = false
        }
    }

    fun buyMore(sym: String, dollars: Double) {
        val s = state
        val h = s.holdings.find { it.symbol == sym } ?: return
        val p = Logic.price(s, h)
        if (p <= 0) { msg = "ยังไม่มีราคาล่าสุด ลองรีเฟรชก่อน"; return }
        change { st ->
            st.copy(
                holdings = st.holdings.map { if (it.symbol == sym) it.copy(units = it.units + dollars / p) else it },
                peak = st.peak + dollars
            )
        }
        waterKey += 1
        sheet = null
        msg = "รดน้ำ $sym ${usd(dollars)} ต้นไม้โตขึ้นแล้ว"
    }

    /** Records a (partial) sale in the app only; no order is sent to any broker. */
    fun sell(sym: String, units: Double) {
        val h = state.holdings.find { it.symbol == sym } ?: return
        if (units <= 0.0) return
        val p = Logic.price(state, h)
        if (units >= h.units * 0.9999) {
            change { st -> st.copy(holdings = st.holdings.filter { it.symbol != sym }, peak = 0.0) }
            sheet = null
            msg = "ขาย $sym ทั้งหมดแล้ว กิ่งนี้ถูกตัดออก"
            return
        }
        val left = h.units - units
        change { st ->
            st.copy(
                holdings = st.holdings.map {
                    if (it.symbol == sym) it.copy(units = left, unitsBase = if (it.unitsBase > 0.0) minOf(it.unitsBase, left) else it.unitsBase) else it
                },
                peak = 0.0
            )
        }
        sheet = null
        msg = "ลด $sym ลง " + String.format(Locale.US, "%.4f", units) + " หน่วย" + (if (p > 0) " (" + usd(units * p) + ")" else "")
    }

    fun setUnits(sym: String, units: Double) {
        change { st ->
            st.copy(holdings = st.holdings.map { if (it.symbol == sym) it.copy(units = units, unitsBase = units) else it }, peak = 0.0)
        }
        msg = "แก้จำนวนหน่วย $sym แล้ว"
    }

    fun remove(sym: String) {
        change { st -> st.copy(holdings = st.holdings.filter { it.symbol != sym }, peak = 0.0) }
        sheet = null
        msg = "ลบกิ่ง $sym แล้ว"
    }

    fun harvest(id: String, reinvest: Boolean) {
        val s = state
        val found = Logic.fruitById(s, id) ?: return
        val h = found.first
        val f = found.second
        if (!f.ripe) return
        val amt = h.units * f.perUnit
        val price = Logic.price(s, h)
        if (reinvest && price <= 0) { msg = "ยังไม่มีราคาล่าสุด ลองรีเฟรชก่อน"; return }
        change { st ->
            if (id in st.harvested) st else {
                val item = HistoryItem(Logic.today(), h.symbol, amt, if (reinvest) "reinvest" else "cash")
                if (reinvest) {
                    st.copy(
                        harvested = st.harvested + id,
                        history = listOf(item) + st.history,
                        holdings = st.holdings.map {
                            if (it.symbol == h.symbol) it.copy(units = it.units + amt / price, sprouts = it.sprouts + 1) else it
                        },
                        peak = st.peak + amt
                    )
                } else {
                    st.copy(harvested = st.harvested + id, history = listOf(item) + st.history, cash = st.cash + amt)
                }
            }
        }
        sheet = null
        msg = if (reinvest) "ผลไม้กลายเป็นกิ่งใหม่บน ${h.symbol}" else "เก็บเงินสด ${usd(amt)} จาก ${h.symbol}"
    }

    fun resetAll() {
        change { AppState(apiKey = it.apiKey) }
        sheet = Sheet.Goal(true)
    }
}

// ---------------------------------------------------------------- activity

class MainActivity : ComponentActivity() {
    private val vm: PTViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Root(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.reload()
        vm.refresh(15 * 60_000L)
    }
}

// ---------------------------------------------------------------- screen

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Root(vm: PTViewModel) {
    val s = vm.state
    val ctx = LocalContext.current
    val water = remember { Animatable(0f) }
    var showUi by remember { mutableStateOf(true) }
    val pages = Logic.treeCount(s)
    val pager = rememberPagerState { pages }
    LaunchedEffect(vm.focusTree) {
        if (vm.focusTree >= 0) {
            pager.animateScrollToPage(vm.focusTree.coerceAtMost(pages - 1))
            vm.focusTree = -1
        }
    }
    val lift by animateFloatAsState(if (showUi) 0.17f else 0.04f, tween(350), label = "lift")

    LaunchedEffect(vm.waterKey) {
        if (vm.waterKey > 0) {
            water.snapTo(0f)
            water.animateTo(1f, tween(1400))
        }
    }
    LaunchedEffect(vm.msg) {
        if (vm.msg != null) {
            delay(3500)
            vm.msg = null
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(s.goal > 0) {
        if (s.goal > 0 && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Box(Modifier.fillMaxSize()) {
        TreeView(vm, water.value, lift, pager)

        if (showUi) Column(Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(10.dp)) { TopCard(vm) }

        if (s.holdings.isEmpty() && s.goal > 0) {
            Text(
                "แตะ “เพิ่มสินทรัพย์” เพื่อปลูกกิ่งแรก",
                Modifier.align(Alignment.Center).padding(24.dp),
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp
            )
        }

        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(10.dp)) {
            vm.msg?.let {
                Surface(
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier.padding(bottom = 8.dp).align(Alignment.CenterHorizontally)
                ) {
                    Text(it, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 14.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (pages > 1) {
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                        Text(
                            "🌳 " + (1..pages).joinToString(" ") { if (it - 1 == pager.currentPage) "●" else "○" } + "  ปัดซ้าย-ขวา",
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 13.sp
                        )
                    }
                } else Spacer(Modifier.height(1.dp))
                FilledTonalButton({ showUi = !showUi }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) {
                    Text(if (showUi) "🙈 ซ่อน" else "👁 แสดงเมนู", maxLines = 1, fontSize = 13.sp)
                }
            }
            if (showUi) FilledTonalButton(
                onClick = { ctx.startActivity(Intent(ctx, DemoActivity::class.java)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("เดโมเทรด") }
            if (showUi) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button({ vm.sheet = Sheet.Search }, Modifier.weight(1f)) { Text("＋ เพิ่ม", maxLines = 1) }
                Button({ vm.sheet = Sheet.Buy(null) }, Modifier.weight(1f)) { Text("💧 รดน้ำ", maxLines = 1) }
                OutlinedButton({ vm.sheet = Sheet.History }, Modifier.weight(1f)) { Text("🧺 ประวัติ", maxLines = 1) }
                OutlinedButton({ vm.sheet = Sheet.Settings }, Modifier.weight(1f)) { Text("⚙ ตั้งค่า", maxLines = 1) }
            }
        }
        SheetHost(vm)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TreeView(vm: PTViewModel, water: Float, lift: Float, pager: androidx.compose.foundation.pager.PagerState) {
    val s = vm.state
    val pct = Logic.dayChange(s).second
    val m = Logic.mood(pct)
    val mood = MOODS[m]
    val inf = rememberInfiniteTransition(label = "t")
    val slow by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(60000, easing = LinearEasing)), label = "slow")
    val fast by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "fast")
    val sway by inf.animateFloat(-0.4f, 1f, infiniteRepeatable(tween(mood.swayMs), RepeatMode.Reverse), label = "sway")
    val pulse by inf.animateFloat(1f, 1.18f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "pulse")
    val cur = rememberUpdatedState(s)
    val curLift = rememberUpdatedState(lift)

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) { drawSky(m, fast, slow, lift) }
        androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            Canvas(
                Modifier.fillMaxSize().pointerInput(page) {
                    detectTapGestures { pos ->
                        val hit = hitTest(cur.value, pos.x, pos.y, size.width.toFloat(), size.height.toFloat(), curLift.value, page)
                        when (hit) {
                            is Hit.FruitHit -> vm.sheet = Sheet.FruitSheet(hit.id)
                            is Hit.BranchHit -> vm.sheet = Sheet.Branch(hit.symbol)
                            null -> {}
                        }
                    }
                }
            ) {
                drawTree(s, pulse, sway * mood.swayDeg, water, lift, slow, page)
            }
        }
    }
}

@Composable
fun TopCard(vm: PTViewModel) {
    val s = vm.state
    val total = Logic.total(s)
    val (chg, pct) = Logic.dayChange(s)
    val mood = MOODS[Logic.mood(pct)]
    val ripe = Logic.ripeCount(s)
    val tradingDay = s.quotes.values.map { it.tradingDay }.filter { it.isNotEmpty() }.maxOrNull()
    val up = pct >= 0

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), contentColor = MaterialTheme.colorScheme.onSurface)) {
        Column(Modifier.padding(12.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(usd(total), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(
                        (if (up) "▲ " else "▼ ") + usd(Math.abs(chg)) + " (" + pctText(pct) + ")  " + mood.emoji + " " + mood.label,
                        color = if (isSystemInDarkTheme()) (if (up) Color(0xFF5FD3A6) else Color(0xFFFF9C8F)) else if (up) Color(0xFF13795B) else Color(0xFFB42318),
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                    )
                }
                AppButton({ vm.refresh(2 * 60_000L) }, enabled = !vm.busy) { Text(if (vm.busy) "กำลังโหลด…" else "↻ รีเฟรช") }
            }
            if (s.goal > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { Logic.progress(s).toFloat() }, modifier = Modifier.fillMaxWidth())
                Text(
                    if (Logic.reachedGoal(s)) "🌸 ถึงเป้าหมาย ${usd0(Logic.goalUsd(s))} แล้ว ต้นไม้ออกดอก"
                    else "ความคืบหน้า ${String.format(Locale.US, "%.1f", total / Logic.goalUsd(s) * 100)}% ของเป้า ${usd0(Logic.goalUsd(s))}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "เงินสดที่เก็บแล้ว ${usd(s.cash)}" + (if (tradingDay != null) " · ราคาล่าสุดวันที่ ${thDate(tradingDay)}" else "") +
                    (s.quotes.values.maxOfOrNull { it.fetchedAt }?.let { " · ดึงข้อมูล " + java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0).toString() } ?: ""),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (ripe > 0) Text("🍊 ผลสุกพร้อมเก็บ $ripe ลูก แตะผลสีส้มบนต้นไม้", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFC2410C))
        }
    }
}

// ---------------------------------------------------------------- sheets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetHost(vm: PTViewModel) {
    val sh = vm.sheet ?: return
    val locked = sh is Sheet.Goal && sh.first
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !locked })
    ModalBottomSheet(onDismissRequest = { if (!locked) vm.sheet = null }, sheetState = state) {
        key(sh) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding()
            ) {
                when (sh) {
                    is Sheet.Goal -> GoalSheet(vm, sh.first)
                    is Sheet.Search -> SearchSheet(vm)
                    is Sheet.Add -> AddSheet(vm, sh.hit)
                    is Sheet.Branch -> BranchSheet(vm, sh.sym)
                    is Sheet.FruitSheet -> FruitSheetView(vm, sh.id)
                    is Sheet.Buy -> BuySheet(vm, sh.sym)
                    is Sheet.Sell -> SellSheet(vm, sh.sym)
                    is Sheet.History -> HistorySheet(vm)
                    is Sheet.Settings -> SettingsSheet(vm)
                }
            }
        }
    }
}

@Composable fun Title(t: String) = Text(t, fontSize = 20.sp, fontWeight = FontWeight.Bold)
@Composable fun Sub(t: String) = Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
@Composable fun Line(a: String, b: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(a, Modifier.weight(1f))
        Text(b, fontWeight = FontWeight.SemiBold)
    }
}
@Composable fun NumField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun GoalSheet(vm: PTViewModel, first: Boolean) {
    val s = vm.state
    val thb = Fmt.cur == "THB" && Fmt.fx > 0
    val cur = if (thb) "THB" else "USD"
    var t by remember {
        mutableStateOf(
            if (s.goal > 0) Math.round(if (thb) Logic.goalUsd(s) * Fmt.fx else Logic.goalUsd(s)).toString()
            else if (thb) "300000" else "10000"
        )
    }
    Title("🎯 เป้าหมายมูลค่าพอร์ต")
    Sub((if (first) "ต้นไม้จะโตเต็มวัยเมื่อพอร์ตถึงเป้าหมายนี้ ตั้งใหม่ได้ภายหลัง" else "ต้นไม้จะปรับความสูงตามเป้าหมายใหม่ทันที") + " (สกุลเงิน $cur)")
    NumField(t, { t = it }, "เป้าหมาย ($cur)")
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (thb) listOf(100000, 500000, 1000000, 5000000) else listOf(10000, 50000, 100000, 1000000)).forEach { v ->
            FilterChip(selected = false, onClick = { t = v.toString() }, label = { Text(compact(v.toDouble(), thb), fontSize = 12.sp, maxLines = 1, softWrap = false) })
        }
    }
    Button({
        val g = num(t)
        if (g == null || g <= 0) { vm.msg = "กรอกเป้าหมายมากกว่า 0" } else {
            vm.setGoal(g, cur)
            vm.sheet = null
        }
    }, Modifier.fillMaxWidth()) { Text(if (first) "เริ่มปลูกต้นไม้" else "บันทึกเป้าหมาย") }
}

@Composable
fun SearchSheet(vm: PTViewModel) {
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Title("🔎 ค้นหาสินทรัพย์")
    Sub("หุ้นและ ETF ตลาดสหรัฐฯ และหุ้นไทย (SET) พิมพ์สัญลักษณ์หรือชื่อ เช่น VOO, SCHD, Apple, PTT, CPALL")
    OutlinedTextField(q, { q = it }, label = { Text("สัญลักษณ์หรือชื่อ") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(
        {
            if (q.isBlank()) return@Button
            scope.launch {
                loading = true; err = null
                try {
                    val r = withContext(Dispatchers.IO) { Market.search(q.trim(), vm.state.apiKey) }
                    res = r
                    if (r.isEmpty()) err = "ไม่พบ “${q.trim()}” ลองสัญลักษณ์อื่น (หุ้นไทยพิมพ์เช่น PTT หรือ PTT.BK)"
                } catch (e: ApiException) {
                    err = e.message
                } catch (e: Exception) {
                    err = "เชื่อมต่อไม่ได้ ลองใหม่เมื่อมีอินเทอร์เน็ต"
                }
                loading = false
            }
        },
        Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !loading
    ) { Text(if (loading) "กำลังค้นหา…" else "ค้นหา") }
    err?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    res.take(10).forEach { h ->
        Row(Modifier.fillMaxWidth().clickable { vm.sheet = Sheet.Add(h) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(h.symbol, fontWeight = FontWeight.Bold)
                Text(h.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(h.type, fontSize = 12.sp)
        }
    }
}

@Composable
fun AddSheet(vm: PTViewModel, hit: SearchHit) {
    var kind by remember { mutableStateOf(if (Fmt.cur == "THB" && Fmt.fx > 0) AmtKind.THB else AmtKind.USD) }
    var v by remember { mutableStateOf(if (kind == AmtKind.THB) "15000" else "500") }
    var existing by remember { mutableStateOf(true) }
    val owned = vm.state.holdings.find { it.symbol == hit.symbol }
    Title(hit.symbol)
    Sub(hit.name + " · " + hit.type)
    if (owned != null) Line("ถืออยู่แล้ว", String.format(Locale.US, "%.4f", owned.units) + " หน่วย")
    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(AmtKind.USD to "เงิน USD", AmtKind.THB to "เงิน THB", AmtKind.UNITS to "จำนวนหน่วย").forEach { (k, label) ->
            FilterChip(
                selected = kind == k,
                onClick = {
                    kind = k
                    v = when (k) { AmtKind.UNITS -> "1"; AmtKind.USD -> "500"; AmtKind.THB -> "15000" }
                },
                label = { Text(label, maxLines = 1) }
            )
        }
    }
    NumField(
        v, { v = it },
        when (kind) {
            AmtKind.UNITS -> "จำนวนหน่วยที่ต้องการเพิ่ม"
            AmtKind.USD -> "จำนวนเงินที่ลงทุน (USD)"
            AmtKind.THB -> "จำนวนเงินที่ลงทุน (THB)"
        }
    )
    Text(
        if (kind == AmtKind.UNITS) "บันทึกตามจำนวนหน่วยที่ใส่"
        else "ระบบจะคำนวณจำนวนหน่วยจากราคาล่าสุด" + (if (kind == AmtKind.THB) "และอัตราแลกเปลี่ยน USD/THB" else ""),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
    )
    if (owned == null) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ถือสินทรัพย์นี้อยู่ก่อนแล้ว")
                Text(
                    if (existing) "จะได้ผลไม้ของงวดที่จ่ายตั้งแต่วันนี้เป็นต้นไป"
                    else "ซื้อวันนี้ จะได้เฉพาะงวดที่ ex-date อยู่ในวันนี้หรือหลังจากนี้",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(existing, { existing = it })
        }
    }
    Text("ระบบจะดึงราคาและปฏิทินปันผลให้อัตโนมัติ (หุ้นไทยไม่กินโควตาคีย์)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button({
        val x = num(v)
        if (x == null || x <= 0) vm.msg = "กรอกจำนวนมากกว่า 0"
        else vm.addHolding(hit, x, kind, existing)
    }, Modifier.fillMaxWidth().padding(top = 10.dp), enabled = !vm.busy) { Text(if (vm.busy) "กำลังเพิ่ม…" else "🌱 เพิ่มลงต้นไม้") }
    AppButton({ vm.sheet = Sheet.Search }) { Text("กลับไปค้นหา") }
}

@Composable
fun BranchSheet(vm: PTViewModel, sym: String) {
    val s = vm.state
    val h = s.holdings.find { it.symbol == sym }
    if (h == null) { Text("ไม่พบกิ่งนี้"); return }
    var editing by remember { mutableStateOf(false) }
    var u by remember { mutableStateOf(String.format(Locale.US, "%.4f", h.units)) }
    var confirm by remember { mutableStateOf(false) }
    val total = Logic.total(s).coerceAtLeast(1.0)
    val q = s.quotes[sym]
    Title(sym)
    Sub(h.name)
    Line("มูลค่าที่ถือ", usd(Logic.value(s, h)))
    Line("จำนวนหน่วย", String.format(Locale.US, "%.4f", h.units))
    Line("ราคาล่าสุด", if (q != null) (if (Logic.isThai(sym)) String.format(Locale.US, "฿%.2f", q.price) else usd(q.price)) + " (" + thDate(q.tradingDay) + ")" else "ยังไม่มี")
    if (q != null) {
        val mins = (System.currentTimeMillis() - q.fetchedAt) / 60_000L
        Line("ดึงข้อมูลล่าสุด", java.time.Instant.ofEpochMilli(q.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0).toString() +
            (if (mins < 60) " ($mins นาทีที่แล้ว)" else if (mins < 1440) " (${mins / 60} ชม. ที่แล้ว)" else " (${mins / 1440} วันที่แล้ว)"))
    }
    Line("สัดส่วนในพอร์ต", String.format(Locale.US, "%.1f%%", Logic.value(s, h) / total * 100))
    val dc = s.divs[sym]
    Spacer(Modifier.height(8.dp))
    Text("ปันผลที่กำลังจะมาถึง", fontWeight = FontWeight.Bold)
    val fs = Logic.fruits(s, h)
    if (dc == null) Sub("ยังไม่ได้ดึงปฏิทินปันผล กดรีเฟรช")
    else if (dc.events.isEmpty()) Sub("สินทรัพย์นี้ไม่มีข้อมูลปันผล กิ่งจึงออกดอกแทนผลไม้")
    else if (fs.isEmpty()) Sub("ยังไม่มีงวดที่ประกาศวันจ่ายใน 45 วันข้างหน้า")
    fs.forEach { f ->
        Line(thDate(f.payDate) + (if (f.est) " (ประมาณ)" else "") + (if (f.ripe) " · สุกแล้ว" else " · อีก ${f.daysLeft} วัน"), usd(h.units * f.perUnit))
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ vm.sheet = Sheet.Buy(sym) }, Modifier.weight(1f)) { Text("💧 รดน้ำกิ่งนี้") }
        OutlinedButton({ editing = !editing }, Modifier.weight(1f)) { Text("แก้จำนวนหน่วย") }
    }
    if (editing) {
        NumField(u, { u = it }, "จำนวนหน่วยทั้งหมดที่ถืออยู่")
        Button({
            val v = num(u)
            if (v == null || v <= 0) vm.msg = "กรอกจำนวนหน่วยมากกว่า 0" else { vm.setUnits(sym, v); editing = false }
        }, Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("บันทึก") }
    }
    AppButton({ if (!confirm) confirm = true else vm.remove(sym) }, danger = true) {
        Text(if (confirm) "แตะอีกครั้งเพื่อลบกิ่ง $sym" else "ลบกิ่งนี้", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun FruitSheetView(vm: PTViewModel, id: String) {
    val s = vm.state
    val found = Logic.fruitById(s, id)
    if (found == null) { Text("ผลไม้นี้ถูกเก็บไปแล้วหรือไม่อยู่ในช่วงแสดงผล"); return }
    val h = found.first
    val f = found.second
    val amt = h.units * f.perUnit
    val p = Logic.price(s, h)
    Title("🍊 ปันผล ${h.symbol}")
    Sub(if (f.ripe) "สุกแล้ว พร้อมเก็บเกี่ยว" else "ยังไม่สุก")
    Line("วันจ่ายตามประกาศ", thDate(f.payDate))
    Line("ยอดที่จะได้ (ก่อนหักภาษี)", usd(amt))
    Line("ต่อหน่วย", usd4(f.perUnit))
    if (f.est) Text("วันจ่ายและจำนวนนี้เป็นการประมาณจากปีก่อน (หุ้นไทยไม่มีวันจ่ายจริงล่วงหน้า) จะปรับให้ตรงเมื่อประกาศจริง", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (f.ripe) {
        if (p > 0) Line("ถ้าลงทุนต่อ จะได้เพิ่ม", String.format(Locale.US, "%.4f", amt / p) + " หน่วย")
        Text("การเก็บเกี่ยวนี้บันทึกในแอปเท่านั้น ไม่ได้โอนเงินหรือซื้อขายในบัญชีโบรกเกอร์ของคุณ", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.harvest(id, false) }, Modifier.weight(1f)) { Text("💵 เก็บเป็นเงินสด") }
            Button({ vm.harvest(id, true) }, Modifier.weight(1f)) { Text("🌱 ลงทุนต่อ") }
        }
    } else {
        Line("อีก", "${f.daysLeft} วัน")
    }
}

@Composable
fun BuySheet(vm: PTViewModel, start: String?) {
    val s = vm.state
    if (s.holdings.isEmpty()) { Title("💧 รดน้ำต้นไม้"); Sub("ยังไม่มีสินทรัพย์ เพิ่มสินทรัพย์ก่อน"); return }
    var sym by remember { mutableStateOf(start ?: s.holdings.first().symbol) }
    var thb by remember { mutableStateOf(Fmt.cur == "THB" && Fmt.fx > 0) }
    var amt by remember { mutableStateOf(if (thb) "15000" else "500") }
    Title("💧 รดน้ำต้นไม้")
    Sub("บันทึกการซื้อเพิ่มในแอป ที่ราคาล่าสุด ไม่ได้ส่งคำสั่งซื้อจริง")
    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        s.holdings.forEach { h -> FilterChip(selected = h.symbol == sym, onClick = { sym = h.symbol }, label = { Text(h.symbol) }) }
    }
    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !thb, onClick = { thb = false; amt = "500" }, label = { Text("เงิน USD") })
        FilterChip(selected = thb, onClick = { thb = true; amt = "15000" }, label = { Text("เงิน THB") })
    }
    NumField(amt, { amt = it }, if (thb) "จำนวนเงิน (THB)" else "จำนวนเงิน (USD)")
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (thb) listOf(1000, 5000, 15000, 30000) else listOf(100, 500, 1000, 5000)).forEach { v ->
            FilterChip(selected = false, onClick = { amt = v.toString() }, label = { Text(compact(v.toDouble(), thb), maxLines = 1, softWrap = false) })
        }
    }
    Button({
        val a = num(amt)
        if (a == null || a <= 0) { vm.msg = "กรอกจำนวนเงินมากกว่า 0"; return@Button }
        if (thb) {
            if (vm.state.fx <= 0.0) { vm.msg = "ยังไม่มีอัตราแลกเปลี่ยน ตั้งอัตราในหน้าตั้งค่าก่อน"; return@Button }
            vm.buyMore(sym, a / vm.state.fx)
        } else {
            vm.buyMore(sym, a)
        }
    }, Modifier.fillMaxWidth()) { Text("รดน้ำ") }
}

@Composable
fun HistorySheet(vm: PTViewModel) {
    val s = vm.state
    Title("🧺 ประวัติการเก็บเกี่ยว")
    Sub("รวมทั้งหมด ${usd(s.history.sumOf { it.amount })} (${s.history.size} ลูก) · เงินสดคงเหลือ ${usd(s.cash)}")
    if (s.history.isEmpty()) Text("ยังไม่มีผลที่เก็บ แตะผลสีส้มบนต้นไม้เมื่อสุก")
    s.history.forEach { x ->
        Line(thDate(x.date) + " · " + x.symbol + " · " + (if (x.mode == "cash") "เงินสด" else "ลงทุนต่อ"), usd(x.amount))
    }
}

@Composable
fun SettingsSheet(vm: PTViewModel) {
    val s = vm.state
    var key by remember { mutableStateOf(s.apiKey) }
    var confirm by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Title("⚙ ตั้งค่า")
    Sub("คีย์ Alpha Vantage ไม่บังคับ ใช้ดึงปฏิทินปันผลหุ้นสหรัฐฯ (ราคาและหุ้นไทยไม่ต้องใช้คีย์) เก็บไว้ในเครื่องนี้เท่านั้น")
    OutlinedTextField(key, { key = it }, label = { Text("คีย์ API ของ Alpha Vantage") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    AppButton({ uri.openUri("https://www.alphavantage.co/support/") }) { Text("เปิดหน้าขอคีย์ฟรี") }
    Button({
        vm.setKey(key)
        vm.msg = "บันทึกคีย์แล้ว"
        vm.sheet = null
        vm.refresh(0L)
    }, Modifier.fillMaxWidth()) { Text("บันทึกคีย์และดึงข้อมูล") }

    Spacer(Modifier.height(14.dp))
    Text("สกุลเงินที่แสดง", fontWeight = FontWeight.Bold)
    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = s.currency == "USD", onClick = { vm.setCurrency("USD") }, label = { Text("ดอลลาร์ (USD)") })
        FilterChip(selected = s.currency == "THB", onClick = { vm.setCurrency("THB") }, label = { Text("บาท (THB)") })
    }
    val rateInfo = if (s.fx > 0) {
        "1 USD = " + String.format(Locale.US, "%.4f", s.fx) + " THB" + " (อัปเดตอัตโนมัติ)"
    } else "ยังไม่มีอัตราแลกเปลี่ยน"
    Text(rateInfo, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(10.dp))
    val wctx = LocalContext.current
    OutlinedButton({
        try {
            wctx.startActivity(
                Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(wctx, TreeWallpaperService::class.java))
            )
        } catch (e: Exception) {
            vm.msg = "เครื่องนี้ไม่รองรับการตั้งวอลเปเปอร์สดจากแอป"
        }
    }, Modifier.fillMaxWidth()) { Text("🖼 ตั้งเป็นวอลเปเปอร์สด (ต้นไม้ขยับจริง)") }
    OutlinedButton({ wctx.startActivity(Intent(wctx, FundsActivity::class.java)) }, Modifier.fillMaxWidth()) { Text("📊 สแกนกองทุน ETF (จัดอันดับถูก-แพง)") }
    OutlinedButton({ vm.sheet = Sheet.Sell(null) }, Modifier.fillMaxWidth()) { Text("📉 ลดจำนวนหุ้น (ขายบางส่วน)") }
    OutlinedButton({ vm.sheet = Sheet.Goal(false) }, Modifier.fillMaxWidth()) { Text("🎯 เปลี่ยนเป้าหมายพอร์ต (${usd0(Logic.goalUsd(s))})") }
    AppButton({ if (!confirm) confirm = true else vm.resetAll() }, danger = true) {
        Text(if (confirm) "แตะอีกครั้งเพื่อล้างข้อมูลทั้งหมด" else "ล้างข้อมูลและเริ่มใหม่", color = MaterialTheme.colorScheme.error)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "ข้อมูลตลาดมาจากผู้ให้บริการภายนอก คีย์ฟรีอัปเดตราคาสิ้นวันและมีโควตาต่อวันจำกัด ข้อมูลอาจล่าช้าหรือคลาดเคลื่อน " +
            "อัตราแลกเปลี่ยนเป็นค่าอ้างอิง อาจต่างจากอัตราของโบรกเกอร์หรือธนาคาร " +
            "แอปนี้ไม่ใช่คำแนะนำการลงทุน และไม่ได้เชื่อมบัญชีโบรกเกอร์หรือส่งคำสั่งซื้อขาย ตลาดสหรัฐฯ เท่านั้น",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun SellSheet(vm: PTViewModel, start: String?) {
    val s = vm.state
    Title("📉 ลดจำนวนหุ้น")
    if (s.holdings.isEmpty()) { Sub("ยังไม่มีสินทรัพย์ในต้นไม้"); return }
    Sub("บันทึกการขายในแอปที่ราคาล่าสุด ไม่ได้ส่งคำสั่งขายจริง")
    var sym by remember { mutableStateOf(start ?: s.holdings.first().symbol) }
    var kind by remember { mutableStateOf(if (Fmt.cur == "THB" && Fmt.fx > 0) AmtKind.THB else AmtKind.USD) }
    var v by remember { mutableStateOf("") }
    val h = s.holdings.find { it.symbol == sym } ?: s.holdings.first()
    val price = Logic.price(s, h)
    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        s.holdings.forEach { x -> FilterChip(selected = x.symbol == sym, onClick = { sym = x.symbol; v = "" }, label = { Text(x.symbol) }) }
    }
    Line("ถืออยู่", String.format(Locale.US, "%.4f", h.units) + " หน่วย · " + usd(Logic.value(s, h)))
    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(AmtKind.USD to "เงิน USD", AmtKind.THB to "เงิน THB", AmtKind.UNITS to "จำนวนหน่วย").forEach { (k, label) ->
            FilterChip(selected = kind == k, onClick = { kind = k; v = "" }, label = { Text(label, maxLines = 1) })
        }
    }
    NumField(v, { v = it }, when (kind) {
        AmtKind.UNITS -> "จำนวนหน่วยที่ขาย"
        AmtKind.USD -> "มูลค่าที่ขาย (USD)"
        AmtKind.THB -> "มูลค่าที่ขาย (THB)"
    })
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(25, 50, 75, 100).forEach { pct ->
            FilterChip(selected = false, onClick = {
                val u = h.units * pct / 100.0
                v = when (kind) {
                    AmtKind.UNITS -> String.format(Locale.US, "%.4f", u)
                    AmtKind.USD -> String.format(Locale.US, "%.2f", u * price)
                    AmtKind.THB -> String.format(Locale.US, "%.2f", u * price * Fmt.fx)
                }
            }, label = { Text("$pct%", maxLines = 1) })
        }
    }
    Button({
        val x = num(v)
        if (x == null || x <= 0) { vm.msg = "กรอกจำนวนมากกว่า 0"; return@Button }
        val units = when (kind) {
            AmtKind.UNITS -> x
            AmtKind.USD -> if (price > 0) x / price else 0.0
            AmtKind.THB -> if (price > 0 && vm.state.fx > 0) x / vm.state.fx / price else 0.0
        }
        if (units <= 0.0) vm.msg = "ยังไม่มีราคาหรืออัตราแลกเปลี่ยน ลองรีเฟรชก่อน"
        else if (units > h.units * 1.0001) vm.msg = "มากกว่าที่ถืออยู่"
        else vm.sell(sym, units)
    }, Modifier.fillMaxWidth()) { Text("ยืนยันการลด") }
}
