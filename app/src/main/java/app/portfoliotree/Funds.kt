package app.portfoliotree

import android.content.Context
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import java.util.concurrent.atomic.AtomicInteger
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

// ---------------------------------------------------------------- data

data class SectorEtf(val sym: String, val alt: String, val sector: String, val other: Boolean = false, val kind: String = "", val intl: Boolean = false, val parent: String = "")

/** One part of an asset's score, shown on its detail page. */
data class Factor(val label: String, val value: String, val score: Double?, val weight: Double, val hint: String)

val FUND_SECTORS = listOf(
    SectorEtf("XLK", "VGT", "เทคโนโลยี"),
    SectorEtf("XLC", "VOX", "สื่อสาร"),
    SectorEtf("XLY", "VCR", "สินค้าฟุ่มเฟือย"),
    SectorEtf("XLP", "VDC", "สินค้าจำเป็น"),
    SectorEtf("XLE", "VDE", "พลังงาน"),
    SectorEtf("XLF", "VFH", "การเงิน"),
    SectorEtf("XLV", "VHT", "สุขภาพ"),
    SectorEtf("XLI", "VIS", "อุตสาหกรรม"),
    SectorEtf("XLB", "VAW", "วัสดุ"),
    SectorEtf("XLRE", "VNQ", "อสังหาริมทรัพย์"),
    SectorEtf("XLU", "VPU", "สาธารณูปโภค")
)

/** Bitcoin itself. IBIT only has prices since 2024, too few weeks for EMA200; it stays as the fund alternative. */
internal const val BITCOIN = "BTC-USD"
internal const val BITCOIN_FUND = "IBIT"

/** Assets outside the 11 sectors: no stock holdings, so they are judged on their own measures (scripts/fund_scan.py). */
val FUND_OTHERS = listOf(
    SectorEtf(BITCOIN, "IBIT", "บิตคอยน์", true, "btc"),
    SectorEtf("GLD", "IAU", "ทองคำ", true, "gold"),
    SectorEtf("TLT", "IEF", "พันธบัตรรัฐบาลสหรัฐฯ ระยะยาว", true, "bond"),
    SectorEtf("BND", "AGG", "พันธบัตรรวมสหรัฐฯ", true, "bond")
)

/** Groups 12 and 13: stocks outside the US, ranked with the 11 sectors (P/E against the US sector median). */
val FUND_INTL = listOf(
    SectorEtf("VEA", "EFA", "หุ้นประเทศพัฒนาแล้ว", intl = true),
    SectorEtf("VWO", "IEMG", "หุ้นตลาดเกิดใหม่", intl = true)
)

/** Countries inside groups 12 and 13, ranked within their own group (P/E against the countries' median). alt = region label. */
internal const val MALAYSIA_FUND = "EWM"
internal const val RETIRED_INDONESIA_FUND = "EIDO"

/** Thailand is ranked from the SET50 stocks themselves instead of the THD ETF. Update when SET revises the index (every Jan 1 and Jul 1). */
internal const val SET50_FUND = "SET50"
internal const val RETIRED_THAILAND_FUND = "THD"
/** The 15 largest SET50 stocks by market value, Dec 2026 (same list as fund_scan.py; review with the twice-yearly index revision). */
internal val SET50_STOCKS = listOf(
    "DELTA", "PTT", "ADVANC", "GULF", "AOT", "KTB", "KBANK", "PTTEP",
    "SCB", "CPALL", "TRUE", "BBL", "BDMS", "CPN", "SCC"
).map { "$it.BK" }
internal val SET50_INDEX = listOf("^SET50.BK", "^SET.BK")

val FUND_COUNTRIES = listOf(
    SectorEtf("EWJ", "พัฒนาแล้ว", "ญี่ปุ่น", parent = "VEA"),
    SectorEtf("EWU", "พัฒนาแล้ว", "อังกฤษ", parent = "VEA"),
    SectorEtf("EWC", "พัฒนาแล้ว", "แคนาดา", parent = "VEA"),
    SectorEtf("EWG", "พัฒนาแล้ว", "เยอรมนี", parent = "VEA"),
    SectorEtf("EWQ", "พัฒนาแล้ว", "ฝรั่งเศส", parent = "VEA"),
    SectorEtf("EWL", "พัฒนาแล้ว", "สวิตเซอร์แลนด์", parent = "VEA"),
    SectorEtf("EWA", "พัฒนาแล้ว", "ออสเตรเลีย", parent = "VEA"),
    SectorEtf("EWS", "พัฒนาแล้ว", "สิงคโปร์", parent = "VEA"),
    SectorEtf("MCHI", "ตลาดเกิดใหม่", "จีน", parent = "VWO"),
    SectorEtf("INDA", "ตลาดเกิดใหม่", "อินเดีย", parent = "VWO"),
    SectorEtf("EWT", "ตลาดเกิดใหม่", "ไต้หวัน", parent = "VWO"),
    SectorEtf("EWY", "ตลาดเกิดใหม่", "เกาหลีใต้", parent = "VWO"),
    SectorEtf("EWZ", "ตลาดเกิดใหม่", "บราซิล", parent = "VWO"),
    SectorEtf("EWW", "ตลาดเกิดใหม่", "เม็กซิโก", parent = "VWO"),
    SectorEtf(MALAYSIA_FUND, "ตลาดเกิดใหม่", "มาเลเซีย", parent = "VWO"),
    SectorEtf(SET50_FUND, "ตลาดเกิดใหม่", "ไทย (SET50)", parent = "VWO")
)


/** Dividend & income funds, shown after bitcoin/gold/bonds. They are NOT part of the 11-sector ranking and the demo trade ETF/top-3 styles. */
internal const val DIV_PARENT = "DIV"
val FUND_DIVIDEND = listOf(
    SectorEtf("SCHD", "ปันผลสหรัฐฯ", "ปันผลคุณภาพ สหรัฐฯ", parent = DIV_PARENT),
    SectorEtf("VYM", "ปันผลสหรัฐฯ", "ปันผลสูง สหรัฐฯ", kind = "ref", parent = DIV_PARENT),
    SectorEtf("VIG", "ปันผลสหรัฐฯ", "ปันผลเติบโต สหรัฐฯ", kind = "ref", parent = DIV_PARENT),
    SectorEtf("HDV", "ปันผลสหรัฐฯ", "ปันผลสูงคุณภาพ สหรัฐฯ", kind = "ref", parent = DIV_PARENT),
    SectorEtf("VYMI", "ปันผลต่างประเทศ", "ปันผลสูง ต่างประเทศ", parent = DIV_PARENT),
    SectorEtf("VNQ", "ปันผลอสังหาฯ", "อสังหาฯ (REIT)", parent = DIV_PARENT),
    // Income funds: valuation (cheap/expensive) is taken from the fund they hold, because option income distorts their own numbers.
    SectorEtf("GPIQ", "Income", "เทคโนโลยี + ออปชันรับรายได้", kind = "proxy:QQQ", parent = DIV_PARENT),
    SectorEtf("IAUI", "Income", "ทอง + ออปชันรับรายได้", kind = "proxy:GLD", parent = DIV_PARENT),
    SectorEtf("QQQ", "อ้างอิง", "Nasdaq-100 (วัดความถูกแพงของ GPIQ)", kind = "ref", parent = DIV_PARENT)
)
/** Rows fetched only for calculations (QQQ for GPIQ, VYM/VIG/HDV for the Top 10 stock pool); not shown in the scanner list. */
internal val DIV_HIDDEN: Set<String> = FUND_DIVIDEND.filter { it.kind == "ref" }.map { it.sym }.toSet()
internal fun SectorEtf.isProxy() = kind.startsWith("proxy:")

val FUND_ALL = FUND_SECTORS + FUND_INTL + FUND_COUNTRIES + FUND_OTHERS + FUND_DIVIDEND

data class StockRow(
    val sym: String, val name: String, val weight: Double,
    val price: Double?, val target: Double?, val upside: Double?,
    val emaDist: Double?, val pe: Double?, val roe: Double?, val score: Double?,
    val de: Double? = null, val margin: Double? = null, val growth: Double? = null, val fund: Double? = null,
    val emaDistW: Double? = null,
    /** Cheap (100) … dear (0) from the cloud scan: 70% against its own past, 30% against its industry; the same in every fund. */
    val valScore: Double? = null,
    /** Several-year view of profits, e.g. "กำไรไม่ลด 7/8 ปี · โตสม่ำเสมอ +16%/ปี", and the debt yardstick that fits the business. */
    val quality: String? = null, val debtLabel: String? = null, val debt: String? = null,
    /** Lost money over the last year, so no P/E can call it cheap or dear. */
    val loss: Boolean = false,
    /** The industry this stock is compared with and that industry's middle P/E; null when judged on its own past alone. */
    val peerPe: Double? = null, val peerGroup: String? = null,
    /** In its DCA zone now: a weekly candle on the weekly EMA200 (see DcaZone in Chart.kt). */
    val dca: Boolean = false,
    /** Dividends paid over the latest 12 months / price; 0 = pays none. */
    val yld: Double? = null,
    /** One unusually large payment made up most of it. */
    val yldOnce: Boolean = false,
    /** 1 base, 2 rising, 3 topping, 4 falling, 0 unknown (see Stages in Stage.kt). */
    val stage: Int = 0,
    /** Yearly profits, oldest first: per share for about 9 years from the cloud, or the last 4 yearly statements. */
    val profits: List<Double> = emptyList()
)

data class EtfRow(
    val sym: String, val alt: String, val sector: String,
    val price: Double?, val ema: Double?, val emaDist: Double?, val upside: Double?,
    val pe: Double?, val roe: Double?, val yld: Double?, val expense: Double?,
    val score: Double?, val holdings: List<StockRow>, val err: String?,
    val other: Boolean = false,
    val de: Double? = null, val margin: Double? = null, val growth: Double? = null, val fund: Double? = null,
    val peRef: Double? = null,
    val factors: List<Factor> = emptyList(),
    val intl: Boolean = false,
    val parent: String = "",
    val emaW: Double? = null, val emaDistW: Double? = null, val dca: Boolean = false, val yldOnce: Boolean = false, val stage: Int = 0,
    /** Dividend group only: real 12-month yield, 5-year dividend growth, years paid out of the last 5. */
    val dyld: Double? = null, val dgrow: Double? = null, val dyears: Double? = null,
    /** Cheap (100) … dear (0) against the fund's own past, and the measures behind it (scripts/valuation.py). */
    val valScore: Double? = null, val valParts: List<Factor> = emptyList(),
    /** Set when the fund only looks cheap because profits are unusually high right now. */
    val warn: String? = null,
    /** Median yearly profit growth, share of years profit held or rose, and the debt yardstick most holdings use. */
    val growthMed: Double? = null, val upShare: Double? = null, val debtLabel: String? = null, val debt: String? = null,
    val quality: String? = null,
    /** Yearly profits of a single stock the user picked (see StockRow.profits). */
    val profits: List<Double> = emptyList()
)

data class FundScan(val rows: List<EtfRow>, val at: Long)

internal fun FundScan?.needsRefresh(): Boolean =
    this == null || System.currentTimeMillis() - at > 6 * 3_600_000L || rows.none { it.sym == MALAYSIA_FUND } || rows.none { it.sym == SET50_FUND } || rows.none { it.sym == "VYMI" } || rows.none { it.sym == BITCOIN } || rows.none { it.valScore != null }

private fun JSONObject.putN(k: String, v: Any?) { put(k, v ?: JSONObject.NULL) }
private fun JSONObject.dN(k: String): Double? = if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
private fun JSONObject.list(k: String): List<Double> = optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optDouble(it) }.filter { !it.isNaN() } } ?: emptyList()
private fun JSONObject.sN(k: String): String? = if (!has(k) || isNull(k)) null else optString(k)

/** What the list shows. Nothing chosen in a group means all of it; the groups must all match. */
data class ListFilter(
    val markets: Set<String> = emptySet(), val stages: Set<Int> = emptySet(), val dca: Boolean = false,
    val low: Int = 0, val high: Int = 100
) {
    val on: Boolean get() = this != ListFilter()
    fun fits(score: Double?, stage: Int, inZone: Boolean): Boolean =
        (stages.isEmpty() || stage in stages) && (!dca || inZone) &&
            ((low == 0 && high == 100) || (score != null && Math.round(score).toInt() in low..high))
    fun market(m: String) = markets.isEmpty() || m in markets
    fun text(): String = listOfNotNull(
        MARKETS.filter { it in markets }.joinToString("+").ifEmpty { null },
        if (stages.isEmpty()) null else "Stage " + stages.sorted().joinToString("+"),
        if (dca) "DCA Zone" else null,
        if (low == 0 && high == 100) null else "คะแนน $low–$high"
    ).joinToString(" · ")
}

internal const val TH = "ไทย"
internal const val US = "US"
internal const val ELSE = "อื่นๆ"
internal val MARKETS = listOf(TH, US, ELSE)

/** One heading in the filtered list with the funds and stocks under it. */
private class Hits(val key: String, val title: String, val funds: List<EtfRow>, val stocks: List<StockRow>) {
    val size get() = funds.size + stocks.size
}

private val WORLD: Set<String> = (FUND_INTL + FUND_COUNTRIES).map { it.sym }.toSet() + "VYMI" - "SET50"

private fun marketOf(r: EtfRow): String = when {
    r.sym == "SET50" || r.sym.endsWith(".BK") -> TH
    r.other || r.sym in WORLD || r.sym == "IAUI" || r.sym.contains('.') -> ELSE
    else -> US
}

/** Filtered list by group. Foreign stocks are left out: only the country shows, when its own ETF fits. */
private fun hitsOf(rows: List<EtfRow>, f: ListFilter, weekly: Boolean): List<Hits> {
    val best = { x: Double? -> x ?: -1.0 }
    fun fits(r: EtfRow) = f.market(marketOf(r)) && f.fits(r.scoreFor(weekly), r.stage, r.dca)
    val out = ArrayList<Hits>()
    val main = rows.filter { it.parent != CUSTOM_PARENT }
    out.add(Hits("own", "ที่เลือกเอง", rows.filter { it.parent == CUSTOM_PARENT && fits(it) }.sortedByDescending { best(it.scoreFor(weekly)) }, emptyList()))
    val seen = HashSet<String>()
    // groups with their own stocks: US sectors, then SET50, then the US dividend funds (hidden ones only lend their stocks)
    val groups = main.filter { marketOf(it) != ELSE && it.parent.isEmpty() }.sortedByDescending { best(it.scoreFor(weekly)) } +
        main.filter { it.sym == "SET50" && it.parent.isNotEmpty() } + main.filter { marketOf(it) == US && it.parent == DIV_PARENT }
    for (g in groups) {
        val stocks = if (!f.market(marketOf(g))) emptyList() else
            g.holdings.filter { f.fits(it.scoreFor(weekly), it.stage, it.dca) && seen.add(it.sym) }.sortedByDescending { best(it.scoreFor(weekly)) }
        out.add(Hits(g.sym, g.sector + " · " + g.sym, if (g.sym !in DIV_HIDDEN && fits(g)) listOf(g) else emptyList(), stocks))
    }
    val rest = main.filter { marketOf(it) == ELSE && it.sym !in DIV_HIDDEN && fits(it) }.sortedByDescending { best(it.scoreFor(weekly)) }
    out.add(Hits("world", "ประเทศและภูมิภาค", rest.filter { it.sym in WORLD }, emptyList()))
    out.add(Hits("macro", "บิตคอยน์ ทองคำ พันธบัตร", rest.filter { it.sym !in WORLD }, emptyList()))
    return out.filter { it.size > 0 }
}

object FundStore {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("funds", Context.MODE_PRIVATE)

    fun load(c: Context): FundScan? = prefs(c).getString("scan", null)?.let { parse(it) }

    /** Stores ready-made JSON (from the cloud scan) after checking that it parses. */
    /** EMA200 time frame switch: weekly (default) or daily. */
    fun weekly(c: Context): Boolean = prefs(c).getBoolean("weekly", true)
    fun setWeekly(c: Context, v: Boolean) { prefs(c).edit().putBoolean("weekly", v).apply() }

    fun filter(c: Context): ListFilter = prefs(c).let { p ->
        ListFilter(
            p.getStringSet("fMarkets", emptySet())?.toSet() ?: emptySet(),
            p.getStringSet("fStages", emptySet())?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet(),
            p.getBoolean("fDca", false), p.getInt("fLow", 0), p.getInt("fHigh", 100)
        )
    }
    fun setFilter(c: Context, f: ListFilter) {
        prefs(c).edit().putStringSet("fMarkets", f.markets).putStringSet("fStages", f.stages.map { it.toString() }.toSet())
            .putBoolean("fDca", f.dca).putInt("fLow", f.low).putInt("fHigh", f.high).apply()
    }

    /** Scanner sections the user folded away (keys like "filter", "rank", "other", "div", "custom"). */
    fun folds(c: Context): Set<String> = prefs(c).getStringSet("folds", emptySet())?.toSet() ?: emptySet()
    fun setFolds(c: Context, v: Set<String>) { prefs(c).edit().putStringSet("folds", v).apply() }

    /**
     * The cloud file is small, so look for a newer one whenever the last look was over 15 minutes ago or the app was
     * updated since: after an update the stored scores still come from the old formula.
     */
    fun shouldLook(c: Context): Boolean {
        val last = prefs(c).getLong("lookedAt", 0L)
        val installed = try { c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L }
        return System.currentTimeMillis() - last > 15 * 60_000L || last < installed
    }
    fun markLooked(c: Context) { prefs(c).edit().putLong("lookedAt", System.currentTimeMillis()).apply() }

    fun saveRaw(c: Context, raw: String) { prefs(c).edit().putString("scan", raw).apply() }

    private fun factorsOf(fa: JSONArray?): List<Factor> = (0 until (fa?.length() ?: 0)).map { k ->
        val f = fa!!.getJSONObject(k)
        Factor(f.optString("label"), f.optString("value"), f.dN("score"), f.optDouble("weight", 0.0), f.optString("hint"))
    }

    private fun toJson(fs: List<Factor>): JSONArray = JSONArray().also { fa ->
        fs.forEach { f ->
            val j = JSONObject()
            j.put("label", f.label); j.put("value", f.value); j.putN("score", f.score); j.put("weight", f.weight); j.put("hint", f.hint)
            fa.put(j)
        }
    }

    fun parse(raw: String): FundScan? = try {
        run {
            val o = JSONObject(raw)
            val arr = o.getJSONArray("rows")
            val rows = (0 until arr.length()).map { i ->
                val r = arr.getJSONObject(i)
                val ha = r.optJSONArray("holdings") ?: JSONArray()
                val hs = (0 until ha.length()).map { j ->
                    val h = ha.getJSONObject(j)
                    StockRow(
                        h.optString("sym"), h.optString("name"), h.optDouble("weight", 0.0),
                        h.dN("price"), h.dN("target"), h.dN("upside"), h.dN("emaDist"), h.dN("pe"), h.dN("roe"), h.dN("score"),
                        h.dN("de"), h.dN("margin"), h.dN("growth"), h.dN("fund"), h.dN("emaDistW"), h.dN("val"),
                        h.sN("quality"), h.sN("debtLabel"), h.sN("debt"), h.optBoolean("loss", false),
                        h.dN("peerPe"), h.sN("peerGroup"), h.optBoolean("dca", false), h.dN("yld"), h.optBoolean("yldOnce", false), h.optInt("stage", 0), h.list("profits")
                    )
                }
                EtfRow(
                    r.optString("sym"), r.optString("alt"), r.optString("sector"),
                    r.dN("price"), r.dN("ema"), r.dN("emaDist"), r.dN("upside"),
                    r.dN("pe"), r.dN("roe"), r.dN("yld"), r.dN("expense"), r.dN("score"), hs, r.sN("err"),
                    r.optBoolean("other", false),
                    r.dN("de"), r.dN("margin"), r.dN("growth"), r.dN("fund"), r.dN("peRef"),
                    factorsOf(r.optJSONArray("factors")),
                    r.optBoolean("intl", false),
                    r.optString("parent", ""),
                    r.dN("emaW"), r.dN("emaDistW"), r.optBoolean("dca", false), r.optBoolean("yldOnce", false), r.optInt("stage", 0), r.dN("dyld"), r.dN("dgrow"), r.dN("dyears"),
                    r.dN("val"), factorsOf(r.optJSONArray("valParts")), r.sN("warn"),
                    r.dN("growthMed"), r.dN("upShare"), r.sN("debtLabel"), r.sN("debt"), r.sN("quality"), r.list("profits")
                )
            }
            val current = rows.filterNot { it.sym == RETIRED_INDONESIA_FUND || it.sym == RETIRED_THAILAND_FUND }
            FundScan(current, o.optLong("at", 0L))
        }
    } catch (e: Exception) {
        null
    }

    fun save(c: Context, s: FundScan) {
        val arr = JSONArray()
        s.rows.forEach { r ->
            val o = JSONObject()
            o.put("sym", r.sym); o.put("alt", r.alt); o.put("sector", r.sector)
            o.putN("price", r.price); o.putN("ema", r.ema); o.putN("emaDist", r.emaDist); o.putN("upside", r.upside)
            o.putN("pe", r.pe); o.putN("roe", r.roe); o.putN("yld", r.yld); o.putN("expense", r.expense)
            o.putN("score", r.score); o.putN("err", r.err); o.put("other", r.other)
            o.putN("de", r.de); o.putN("margin", r.margin); o.putN("growth", r.growth); o.putN("fund", r.fund); o.putN("peRef", r.peRef)
            o.put("factors", toJson(r.factors))
            o.putN("val", r.valScore); o.put("valParts", toJson(r.valParts)); o.putN("warn", r.warn)
            o.putN("growthMed", r.growthMed); o.putN("upShare", r.upShare); o.putN("debtLabel", r.debtLabel); o.putN("debt", r.debt); o.putN("quality", r.quality); o.put("profits", JSONArray(r.profits))
            o.put("intl", r.intl)
            o.put("parent", r.parent)
            o.putN("emaW", r.emaW); o.putN("emaDistW", r.emaDistW); o.put("dca", r.dca); o.put("yldOnce", r.yldOnce); o.put("stage", r.stage)
            o.putN("dyld", r.dyld); o.putN("dgrow", r.dgrow); o.putN("dyears", r.dyears)
            val ha = JSONArray()
            r.holdings.forEach { h ->
                val j = JSONObject()
                j.put("sym", h.sym); j.put("name", h.name); j.put("weight", h.weight)
                j.putN("price", h.price); j.putN("target", h.target); j.putN("upside", h.upside)
                j.putN("emaDist", h.emaDist); j.putN("pe", h.pe); j.putN("roe", h.roe); j.putN("score", h.score)
                j.putN("de", h.de); j.putN("margin", h.margin); j.putN("growth", h.growth); j.putN("fund", h.fund); j.putN("emaDistW", h.emaDistW); j.putN("val", h.valScore)
                j.put("loss", h.loss); j.put("dca", h.dca); j.putN("yld", h.yld); j.put("yldOnce", h.yldOnce); j.put("stage", h.stage); j.putN("peerPe", h.peerPe); j.putN("peerGroup", h.peerGroup); j.putN("quality", h.quality); j.put("profits", JSONArray(h.profits)); j.putN("debtLabel", h.debtLabel); j.putN("debt", h.debt)
                ha.put(j)
            }
            o.put("holdings", ha)
            arr.put(o)
        }
        val root = JSONObject()
        root.put("rows", arr)
        root.put("at", s.at)
        prefs(c).edit().putString("scan", root.toString()).apply()
    }
}

// ---------------------------------------------------------------- Yahoo Finance (free, no key)

object YF {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    @Volatile private var cookie = ""
    @Volatile private var crumb = ""

    private fun open(u: String): HttpURLConnection {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 15000
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", UA)
        if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
        return c
    }

    private fun fetch(u: String): Pair<Int, String> {
        val c = open(u)
        try {
            val code = c.responseCode
            val st = if (code in 200..299) c.inputStream else c.errorStream
            val body = st?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, body)
        } finally {
            c.disconnect()
        }
    }

    /** Yahoo's quoteSummary needs a session cookie plus a matching "crumb" token. */
    @Synchronized
    private fun ensureCrumb() {
        if (crumb.isNotEmpty()) return
        val c = open("https://fc.yahoo.com")
        try {
            c.responseCode
            val set = c.headerFields.entries
                .filter { it.key != null && it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value }
            cookie = set.joinToString("; ") { it.substringBefore(';') }
        } catch (e: Exception) {
            // the cookie request often returns an error page; only the header matters
        } finally {
            c.disconnect()
        }
        val (code, body) = fetch("https://query1.finance.yahoo.com/v1/test/getcrumb")
        if (code !in 200..299 || body.isBlank() || body.contains("<")) throw ApiException("yahoo: no crumb ($code)")
        crumb = body.trim()
    }

    fun summary(sym: String, modules: String): JSONObject {
        ensureCrumb()
        fun url() = "https://query1.finance.yahoo.com/v10/finance/quoteSummary/" + URLEncoder.encode(sym, "UTF-8") +
            "?modules=" + modules + "&crumb=" + URLEncoder.encode(crumb, "UTF-8")
        var r = fetch(url())
        if (r.first == 401 || r.first == 403) {
            synchronized(this) { crumb = ""; cookie = "" }
            ensureCrumb()
            r = fetch(url())
        }
        if (r.first !in 200..299) throw ApiException("yahoo: summary ${r.first}")
        return JSONObject(r.second).optJSONObject("quoteSummary")?.optJSONArray("result")?.optJSONObject(0)
            ?: throw ApiException("yahoo: no summary")
    }

    /** Daily closes for about two years, oldest first. */
    fun closes(sym: String): List<Double> = series(sym, "2y", "1d")

    fun chart(sym: String, range: String, interval: String, events: String = ""): JSONObject {
        val path = "/v8/finance/chart/" + URLEncoder.encode(sym, "UTF-8") + "?range=$range&interval=$interval" + events
        val (code, body) = if (events.isEmpty()) fetch("https://query1.finance.yahoo.com$path") else {
            val first = runCatching { fetch("https://query1.finance.yahoo.com$path") }.getOrNull()
            first?.takeIf { it.first in 200..299 } ?: fetch("https://query2.finance.yahoo.com$path")
        }
        if (code !in 200..299) throw ApiException("yahoo: chart $code")
        return JSONObject(body).optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)
            ?: throw ApiException("yahoo: no chart")
    }

    /** Whole history at the given interval. range=max makes Yahoo coarsen the candles, so ask by dates instead. */
    fun chartAll(sym: String, interval: String): JSONObject {
        val path = "/v8/finance/chart/" + URLEncoder.encode(sym, "UTF-8") +
            "?period1=0&period2=${System.currentTimeMillis() / 1000 + 86400}&interval=$interval"
        val (code, body) = fetch("https://query1.finance.yahoo.com$path")
        if (code !in 200..299) throw ApiException("yahoo: chart $code")
        return JSONObject(body).optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)
            ?: throw ApiException("yahoo: no chart")
    }

    class SearchHit(val sym: String, val name: String, val isEtf: Boolean, val exchange: String)

    /** Yahoo symbol search, limited to stocks and ETFs on US exchanges or the Thai SET. */
    fun search(q: String): List<SearchHit> {
        val url = "https://query1.finance.yahoo.com/v1/finance/search?q=" + URLEncoder.encode(q.trim(), "UTF-8") +
            "&quotesCount=10&newsCount=0&listsCount=0"
        val (code, body) = fetch(url)
        if (code !in 200..299) throw ApiException("yahoo: search $code")
        val arr = JSONObject(body).optJSONArray("quotes") ?: return emptyList()
        val out = ArrayList<SearchHit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sym = o.optString("symbol")
            val type = o.optString("quoteType")
            if (sym.isBlank() || (type != "ETF" && type != "EQUITY")) continue
            if (sym.contains('.') && !sym.endsWith(".BK")) continue
            if (sym.contains('=') || sym.contains('^')) continue
            val name = o.optString("longname").ifBlank { o.optString("shortname") }.ifBlank { sym }
            out.add(SearchHit(sym, name, type == "ETF", o.optString("exchDisp")))
        }
        return out
    }

    /** Currency of a symbol, from its chart metadata (demo trade only converts USD and THB). */
    fun currency(sym: String): String = chart(sym, "5d", "1d").optJSONObject("meta")?.optString("currency").orEmpty()

    /** Cash dividends per share as (epoch seconds, amount), oldest first (6 years). */
    fun dividends(sym: String): List<Pair<Long, Double>> {
        val d = chart(sym, "6y", "1mo", "&events=div").optJSONObject("events")?.optJSONObject("dividends") ?: return emptyList()
        val out = ArrayList<Pair<Long, Double>>()
        for (k in d.keys()) {
            val o = d.optJSONObject(k) ?: continue
            val amount = o.optDouble("amount", 0.0)
            val t = o.optLong("date", k.toLongOrNull() ?: 0L)
            if (amount > 0 && t > 0) out.add(Pair(t, amount))
        }
        return out.sortedBy { it.first }
    }

    fun series(sym: String, range: String, interval: String): List<Double> {
        val res = chart(sym, range, interval)
        val cl = res.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val out = ArrayList<Double>()
        for (i in 0 until cl.length()) if (!cl.isNull(i)) out.add(cl.getDouble(i))
        val live = res.optJSONObject("meta")?.optDouble("regularMarketPrice", 0.0) ?: 0.0
        if (live > 0.0 && out.isNotEmpty()) out[out.size - 1] = live
        if (out.isEmpty()) throw ApiException("yahoo: empty chart")
        return out
    }
}

private fun JSONObject?.raw(k: String): Double? {
    val o = this?.optJSONObject(k) ?: return null
    if (!o.has("raw") || o.isNull("raw")) return null
    return o.optDouble("raw").takeIf { !it.isNaN() && !it.isInfinite() }
}

/** FRED (US Federal Reserve data), free CSV download without a key. */
object Fred {
    /** Daily values of a series since [from] (yyyy-MM-dd), oldest first; "." rows (holidays) are skipped. */
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun text(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "text/csv,text/plain,*/*")
        try {
            if (c.responseCode !in 200..299) throw ApiException("FRED ตอบรหัส ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Values since [from] (yyyy-MM-dd), oldest first, skipping missing observations. */
    fun series(id: String, from: String): List<Double> = datedSeries(id, from).values.toList()

    fun datedSeries(id: String, from: String): Map<LocalDate, Double> {
        fun parse(date: String, value: String): Pair<LocalDate, Double>? {
            val number = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
            val day = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return null
            return day to number
        }
        val first = try {
            text("https://fred.stlouisfed.org/graph/fredgraph.csv?id=$id&cosd=$from")
                .lineSequence().drop(1).mapNotNull { parse(it.substringBefore(','), it.substringAfter(',', "")) }.toMap()
        } catch (e: Exception) {
            emptyMap()
        }
        if (first.isNotEmpty()) return first.toSortedMap()
        val rows = text("https://fred.stlouisfed.org/data/$id.txt").lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size == 2 && parts[0] >= from) parse(parts[0], parts[1]) else null
            }.toMap()
        if (rows.isEmpty()) throw ApiException("FRED ไม่มีข้อมูล $id")
        return rows.toSortedMap()
    }

}

// ---------------------------------------------------------------- scoring

object FundScore {
    /** Cheap/dear 60%, quality 25%, trend 15%. Same numbers in scripts/fund_scan.py. */
    const val W_VAL = 0.60
    const val W_FUND = 0.25
    const val W_EMA = 0.15
    /** Dividend group: cheap/dear 45%, quality 20%, dividend record 20%, trend 15%. */
    const val W_DIV_VAL = 0.45
    const val W_DIV_PART = 0.20
    /** Limits of the cheap / fair / dear label on the 0–100 valuation score. */
    const val CHEAP = 60.0
    const val DEAR = 40.0
    /** Business quality below this is called weak. */
    const val WEAK = 45

    /** 200-day exponential moving average, seeded with the simple average of the first 200 closes. */
    fun ema200(c: List<Double>): Double? {
        if (c.size < 200) return null
        var e = c.subList(0, 200).average()
        val k = 2.0 / 201.0
        for (i in 200 until c.size) e = c[i] * k + e * (1 - k)
        return e
    }

    private fun clamp01(x: Double) = x.coerceIn(0.0, 1.0)

    /** P/E against the group's median: 0.6x the median or cheaper = 100, 1.4x or dearer = 0. Losses (P/E ≤ 0) are left out. */
    fun peScore(pe: Double?, ref: Double?): Double? {
        if (pe == null || pe <= 0 || ref == null || ref <= 0) return null
        return clamp01((1.4 - pe / ref) / 0.8) * 100
    }

    fun median(xs: List<Double>): Double? {
        val v = xs.filter { it > 0 }.sorted()
        if (v.isEmpty()) return null
        val m = v.size / 2
        return if (v.size % 2 == 1) v[m] else (v[m - 1] + v[m]) / 2
    }

    /**
     * Distance from EMA200. Daily: 10% or more above = 0, 15% or more below = 100.
     * Weekly (a ~4-year line, so prices sit further from it): 50% or more above = 0, 10% or more below = 100.
     */
    fun emaScore(dist: Double?, weekly: Boolean = false): Double? = dist?.let {
        if (weekly) clamp01((50 - it * 100) / 60) * 100 else clamp01((10 - it * 100) / 25) * 100
    }

    /** The phone only sees about 4 yearly statements, too few to call growth steady, so its own scores stop here. */
    private const val SHORT_CAP = 70.0

    /**
     * Quality from the last yearly statements (oldest first), used for the user's own picks the cloud scan does not cover.
     * Same weights as scripts/quality.py: consistency 35%, growth 25%, net margin 20%, ROE 10%, debt 10%.
     */
    fun quality(nets: List<Double>, revenues: List<Double?>, margin: Double?, roe: Double?, debtScore: Double?): Pair<Double, String>? {
        val ch = nets.zipWithNext { a, b -> if (a > 0) maxOf(-1.0, b / a - 1) else if (b > a) 1.0 else -1.0 }
        if (ch.isEmpty()) return null
        val held = ch.count { it >= -0.02 }
        val sorted = ch.sorted()
        val med = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        val worst = sorted.first()
        val steady = 0.6 * clamp01((held.toDouble() / ch.size - 0.4) / 0.6) + 0.4 * clamp01(1 + minOf(worst, 0.0) / 0.4)
        val ms = nets.zip(revenues).mapNotNull { (n, r) -> if (r != null && r > 0) n / r else null }
        val now = margin ?: ms.lastOrNull()
        val m = now?.let {
            val level = clamp01((if (ms.isEmpty()) it else (it + ms.average()) / 2) / 0.30)
            val kept = ms.zipWithNext { a, b -> b - a >= -0.005 }
            if (kept.isEmpty()) level else 0.6 * level + 0.4 * kept.count { k -> k } / kept.size
        }
        val parts = listOfNotNull(
            Pair(steady, 0.35), Pair(clamp01(med / 0.15), 0.25), m?.let { Pair(it, 0.20) },
            roe?.let { Pair(clamp01(it / 0.30), 0.10) }, debtScore?.let { Pair(it, 0.10) }
        )
        val score = 100 * parts.sumOf { it.first * it.second } / parts.sumOf { it.second }
        val text = String.format(Locale.US, "กำไรไม่ลด %d/%d ปี · โตสม่ำเสมอ %+.0f%%/ปี · แย่สุด %+.0f%% · ดูได้แค่งบล่าสุด", held, ch.size, med * 100, worst * 100)
        return Pair(minOf(score, SHORT_CAP), text)
    }

    /**
     * Bitcoin, gold and bonds: factors plus EMA200 at 15%; missing parts are left out and the rest re-weighted.
     * These measures foretell returns only loosely, so each counts half as far from 50. The cheap/dear label uses the full score.
     */
    fun otherTotal(fs: List<Factor>, dist: Double?, weekly: Boolean = false): Double? {
        val parts = fs.mapNotNull { f -> f.score?.let { Pair(50 + (it - 50) / 2, f.weight) } } +
            listOfNotNull(emaScore(dist, weekly)?.let { Pair(it, W_EMA) })
        val w = parts.sumOf { it.second }
        return if (w <= 0) null else parts.sumOf { it.first * it.second } / w
    }

    /** Dividend part, 0–100: yield 5% = full, 5-year growth −5%..+10%, years paid out of the last 5. Missing parts are left out. */
    fun divScore(yld: Double?, growth: Double?, years: Double?): Double? {
        val parts = listOfNotNull(
            yld?.let { clamp01(it / 0.05) },
            growth?.let { clamp01((it + 0.05) / 0.15) },
            years?.let { clamp01(it / 5.0) }
        )
        return if (parts.isEmpty()) null else parts.average() * 100
    }

    fun totalDiv(value: Double?, dist: Double?, fund: Double?, div: Double?, weekly: Boolean = false): Double? {
        val parts = listOfNotNull(
            value?.let { Pair(it, W_DIV_VAL) }, fund?.let { Pair(it, W_DIV_PART) },
            emaScore(dist, weekly)?.let { Pair(it, W_EMA) }, div?.let { Pair(it, W_DIV_PART) }
        )
        val w = parts.sumOf { it.second }
        return if (w <= 0) null else parts.sumOf { it.first * it.second } / w
    }

    /** Cheap/dear 60% + quality 25% + EMA200 15%. Without a valuation there is no score: quality and trend cannot say cheap or dear. */
    fun total(value: Double?, dist: Double?, fund: Double?, weekly: Boolean = false): Double? {
        if (value == null) return null
        val parts = listOfNotNull(
            Pair(value, W_VAL),
            fund?.let { Pair(it, W_FUND) },
            emaScore(dist, weekly)?.let { Pair(it, W_EMA) }
        )
        val w = parts.sumOf { it.second }
        return if (w <= 0) null else parts.sumOf { it.first * it.second } / w
    }
}

/** EMA200 distance for the chosen time frame; weekly falls back to daily when there are fewer than 200 weekly bars. */
fun EtfRow.distFor(weekly: Boolean): Double? = if (weekly) emaDistW ?: emaDist else emaDist
/** Bitcoin's own measure is already the 200-week average, so EMA200 is shown but not counted again. */
fun EtfRow.countsEma(): Boolean = sym != BITCOIN && sym != BITCOIN_FUND
fun EtfRow.weeklyUsed(weekly: Boolean): Boolean = weekly && emaDistW != null
/** The P/E behind the cheap/dear score (top 10 holdings, one-off profits left out), or the whole fund's when there is none. */
fun EtfRow.shownPe(): Double? =
    valParts.firstOrNull { it.label.startsWith("P/E เทียบอดีต") && it.score != null }?.value?.substringBefore(" ")?.toDoubleOrNull() ?: pe
/** True when only one of the measures planned for this fund had enough data, so its label rests on less. */
fun EtfRow.oneMeasure(): Boolean = valParts.filter { it.weight > 0 }.let { p -> p.size > 1 && p.count { it.score != null } == 1 }
/** Cheap/dear score. The user's own picks have no cloud history, so they use P/E against [EtfRow.peRef]. */
fun EtfRow.valuation(): Double? = valScore ?: if (parent == CUSTOM_PARENT) FundScore.peScore(pe, peRef) else null
/** Only the cloud scan knows a stock's own past. Without it there is no label: guessing from other companies' P/E misled. */
fun StockRow.valuation(): Double? = if (loss) null else valScore

/** Cheap, but the business is weak: often cheap for a reason. */
fun weakBargain(value: Double?, fund: Double?): Boolean =
    value != null && value >= FundScore.CHEAP && fund != null && Math.round(fund) < FundScore.WEAK
fun EtfRow.scoreFor(weekly: Boolean): Double? = when {
    (parent == DIV_PARENT || parent == CUSTOM_PARENT) && factors.isNotEmpty() && !other -> {
        // Income fund on gold: valuation from gold's macro factors + EMA200 (75%), dividends 25%.
        val v = FundScore.otherTotal(factors, if (countsEma()) distFor(weekly) else null, weeklyUsed(weekly))
        val d = FundScore.divScore(dyld, dgrow, dyears)
        if (v == null) d else if (d == null) v else v * 0.75 + d * 0.25
    }
    other -> if (valScore == null) null else FundScore.otherTotal(factors, if (countsEma()) distFor(weekly) else null, weeklyUsed(weekly))
    price == null || valuation() == null -> null
    dyld != null || dgrow != null -> FundScore.totalDiv(
        valuation(), distFor(weekly), fund, FundScore.divScore(dyld, dgrow, dyears), weeklyUsed(weekly)
    )
    else -> FundScore.total(valuation(), distFor(weekly), fund, weeklyUsed(weekly))
}
fun StockRow.distFor(weekly: Boolean): Double? = if (weekly) emaDistW ?: emaDist else emaDist
fun StockRow.scoreFor(weekly: Boolean): Double? =
    FundScore.total(valuation(), distFor(weekly), fund, weekly && emaDistW != null)
fun emaLabel(weekly: Boolean, hasWeekly: Boolean): String = when {
    !weekly -> "EMA200 วัน"
    hasWeekly -> "EMA200 สัปดาห์"
    else -> "EMA200 วัน (แท่งสัปดาห์ไม่พอ)"
}

// ---------------------------------------------------------------- scanner

object FundScanner {
    private const val PAUSE = 150L

    private val CASH_LINES = setOf("XTSLA", "VRTPX")

    /** Yahoo's fund lists carry some symbols its own price pages do not know. Same rules in scripts/fund_scan.py. */
    private fun fixSymbol(s: String): String = when {
        Regex("\\d{6}\\.KQ").matches(s) -> s.dropLast(3) + ".KS"
        Regex("\\d{5}").matches(s) -> s.removePrefix("0") + ".HK"
        Regex("[A-Z]{4}\\d{1,2}").matches(s) -> "$s.SA"
        else -> s
    }

    private suspend fun stock(sym: String, name: String, weight: Double, onSector: (String) -> Unit = {}): StockRow {
        var price: Double? = null
        var dist: Double? = null
        try {
            val cl = YF.closes(sym)
            price = cl.last()
            val e = FundScore.ema200(cl)
            if (e != null && e > 0) dist = price / e - 1
        } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        delay(PAUSE)
        var distW: Double? = null
        try {
            val wk = YF.series(sym, "10y", "1wk")
            val ew = FundScore.ema200(wk)
            if (ew != null && ew > 0) distW = (price ?: wk.last()) / ew - 1
        } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        delay(PAUSE)
        var target: Double? = null
        var pe: Double? = null
        var roe: Double? = null
        var de: Double? = null
        var margin: Double? = null
        var growth: Double? = null
        var debtLabel: String? = null
        var debt: String? = null
        var forwardYld: Double? = null
        var quality: Pair<Double, String>? = null
        var profits = emptyList<Double>()
        try {
            val s = YF.summary(sym, "financialData,summaryDetail,assetProfile,incomeStatementHistory")
            val fd = s.optJSONObject("financialData")
            val sd = s.optJSONObject("summaryDetail")
            target = fd.raw("targetMeanPrice")?.takeIf { it > 0 }
            if (price == null) price = fd.raw("currentPrice")
            pe = sd.raw("trailingPE") ?: sd.raw("forwardPE")
            forwardYld = sd.raw("dividendYield") ?: 0.0
            roe = fd.raw("returnOnEquity")
            val sector = s.optJSONObject("assetProfile")?.optString("sector").orEmpty()
            onSector(sector)
            val industry = s.optJSONObject("assetProfile")?.optString("industry").orEmpty()
            val bank = listOf("Banks", "Insurance", "Capital Markets").any { industry.startsWith(it) }
            de = fd.raw("debtToEquity")?.let { it / 100.0 }?.takeIf { !bank }
            var debtScore: Double? = null
            val net = fd.raw("totalDebt")?.minus(fd.raw("totalCash") ?: 0.0)
            val ebitda = fd.raw("ebitda")
            if (de != null) {
                debtLabel = "หนี้/ทุน"; debt = String.format(Locale.US, "%.2f เท่า", de); debtScore = ((2.0 - de) / 2.0).coerceIn(0.0, 1.0)
            } else if (bank) {
                debtLabel = "หนี้/ทุน"; debt = "ไม่ใช้กับธนาคารและประกัน"
            } else if (net != null && ebitda != null) {
                debtLabel = "หนี้สุทธิ/กำไรเงินสด"
                if (net <= 0) { debt = "ไม่มีหนี้สุทธิ"; debtScore = 1.0 }
                else if (ebitda <= 0) { debt = "ขาดทุน"; debtScore = 0.0 }
                else { debt = String.format(Locale.US, "%.1f เท่า", net / ebitda); debtScore = ((5.0 - net / ebitda) / 4.0).coerceIn(0.0, 1.0) }
            }
            margin = fd.raw("profitMargins")
            // Without a trailing P/E Yahoo only has a forecast one, which must not make a loss-maker look cheap.
            if ((margin ?: 0.0) < 0) pe = null
            growth = fd.raw("earningsGrowth")
            val years = s.optJSONObject("incomeStatementHistory")?.optJSONArray("incomeStatementHistory")
            val list = (0 until (years?.length() ?: 0)).mapNotNull { years?.optJSONObject(it) }.reversed().filter { it.raw("netIncome") != null }
            profits = list.map { it.raw("netIncome") ?: 0.0 }
            quality = FundScore.quality(profits, list.map { it.raw("totalRevenue") }, margin, roe, debtScore)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        delay(PAUSE)
        val (yld, once) = paidYield(sym, price, forwardYld)
        val marks = marksNow(sym)
        val up = if (target != null && price != null && price > 0) target / price - 1 else null
        return StockRow(sym, name, weight, price, target, up, dist, pe, roe, null, de, margin, growth, quality?.first, distW, null, quality?.second, debtLabel, debt, (margin ?: 0.0) < 0, dca = marks.first, yld = yld, yldOnce = once, stage = marks.second, profits = profits)
    }

    /** Dividends paid over 12 months / price, and whether one large payment made up most of it (same rules as fund_scan.py).
     *  Yahoo's own trailing yield is not used: for foreign companies it divides kroner or yen by a dollar price. */
    private suspend fun paidYield(sym: String, price: Double?, forward: Double?): Pair<Double?, Boolean> {
        if (price == null || price <= 0) return Pair(null, false)
        val paid = try { YF.dividends(sym).also { delay(PAUSE) } } catch (e: CancellationException) { throw e } catch (e: Exception) { return Pair(forward, false) }
        val now = System.currentTimeMillis() / 1000
        val y = lastYear(paid, now).sum() / price
        return if (y <= 0.0 && (forward ?: 0.0) > 0) Pair(forward, false) else Pair(y, oneOff(paid.filter { it.first > now - 730 * 86400L }, now))
    }

    internal fun lastYear(paid: List<Pair<Long, Double>>, now: Long): List<Double> {
        val got = paid.filter { it.first > now - 380 * 86400L && it.first <= now }
        return got.filter { got.last().first - it.first < 350 * 86400L }.map { it.second }
    }

    internal fun oneOff(paid: List<Pair<Long, Double>>, now: Long): Boolean {
        val cur = lastYear(paid, now)
        val before = lastYear(paid, now - 365 * 86400L)
        if (cur.isEmpty() || before.isEmpty() || cur.sum() <= 2 * before.sum()) return false
        val top = cur.sorted()
        if (top.size > 1 && top.last() <= 2.5 * top[top.size - 2]) return false
        return top.last() > 2.5 * (FundScore.median(paid.map { it.second } - top.last()) ?: return false)
    }

    private suspend fun marksNow(sym: String): Pair<Boolean, Int> = try {
        ChartLoader.weeklyMarks(sym).also { delay(PAUSE) }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Pair(false, 0) }

    private fun weighted(hs: List<StockRow>, f: (StockRow) -> Double?): Double? {
        var sw = 0.0
        var sv = 0.0
        for (h in hs) {
            val v = f(h) ?: continue
            val w = if (h.weight > 0) h.weight else 1.0
            sw += w; sv += w * v
        }
        return if (sw > 0) sv / sw else null
    }

    private const val NO_VALUATION = "ข้อมูลไม่พอสำหรับบอกว่าถูกหรือแพง"

    /** Fund P/E as a weighted harmonic mean (how index providers do it), so one huge P/E cannot dominate. */
    private fun peAgg(hs: List<StockRow>): Double? {
        var sw = 0.0
        var sinv = 0.0
        for (h in hs) {
            val pe = h.pe ?: continue
            if (pe <= 0) continue
            val w = if (h.weight > 0) h.weight else 1.0
            sw += w; sinv += w / pe
        }
        return if (sinv > 0) sw / sinv else null
    }

    private suspend fun etf(s: SectorEtf): EtfRow {
        val set50 = s.sym == SET50_FUND
        var idx = s.sym
        val cl = if (set50) {
            var found: List<Double>? = null
            for (c in SET50_INDEX) { found = try { YF.closes(c) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }; if (found != null) { idx = c; break } }
            found ?: throw ApiException("SET50 index")
        } else YF.closes(s.sym)
        val price = cl.last()
        val ema = FundScore.ema200(cl)
        val dist = if (ema != null && ema > 0) price / ema - 1 else null
        delay(PAUSE)
        var emaW: Double? = null
        try { emaW = FundScore.ema200(YF.series(idx, "10y", "1wk")) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        val distW = if (emaW != null && emaW > 0) price / emaW - 1 else null
        delay(PAUSE)
        var yld: Double? = null
        var expense: Double? = null
        val holdings = ArrayList<StockRow>()
        if (set50) {
            for (sym in SET50_STOCKS) holdings.add(stock(sym, sym.removeSuffix(".BK"), 0.0))
        } else try {
            val sum = YF.summary(s.sym, if (s.other || s.isProxy()) "summaryDetail,fundProfile" else "topHoldings,summaryDetail,fundProfile")
            yld = sum.optJSONObject("summaryDetail").raw("yield")
            expense = sum.optJSONObject("fundProfile")?.optJSONObject("feesExpensesInvestment").raw("annualReportExpenseRatio")
            val arr = sum.optJSONObject("topHoldings")?.optJSONArray("holdings")
            if (arr != null) {
                delay(PAUSE)
                for (i in 0 until minOf(10, arr.length())) {
                    val h = arr.getJSONObject(i)
                    val sym = fixSymbol(h.optString("symbol"))
                    if (sym.isBlank() || sym in CASH_LINES) continue
                    holdings.add(stock(sym, h.optString("holdingName").ifBlank { sym }, h.raw("holdingPercent") ?: 0.0))
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        val up = weighted(holdings) { it.upside }
        val fund = weighted(holdings) { it.fund }
        val ref = FundScore.median(holdings.mapNotNull { it.pe })
        val sorted = holdings
            // Holdings of a fund the user added have no cloud history; compare them with each other so the list can be ranked.
            .map { if (s.parent == CUSTOM_PARENT && !it.loss) it.copy(valScore = FundScore.peScore(it.pe, ref)) else it }
            .map { it.copy(score = it.scoreFor(false)) }
            .sortedByDescending { it.score ?: -1.0 }
        return EtfRow(
            s.sym, s.alt, s.sector, price, ema, dist, up,
            peAgg(holdings), weighted(holdings) { it.roe }, yld, expense,
            null, sorted, null,
            s.other,
            weighted(holdings) { it.de }, weighted(holdings) { it.margin }, weighted(holdings) { it.growth }, fund
        ).copy(emaW = emaW, emaDistW = distW, dca = false).let { row ->
            val marks = marksNow(idx)
            row.copy(dca = marks.first, stage = marks.second)
        }.let { row ->
            if (set50) row else { val (y, once) = paidYield(idx, price, yld); row.copy(yld = y, yldOnce = once) }
        }.let { row ->
            if (s.parent != DIV_PARENT || s.kind == "ref") row else {
                delay(PAUSE)
                try {
                    val st = divStats(YF.dividends(s.sym), price)
                    row.copy(dyld = st.first, dgrow = st.second, dyears = st.third)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { row }
            }
        }
    }

    /** Real 12-month yield, 5-year growth of the yearly dividend total, and how many of the last 5 full years paid. */
    internal fun divStats(divs: List<Pair<Long, Double>>, price: Double): Triple<Double?, Double?, Double?> {
        val nowSec = System.currentTimeMillis() / 1000
        val ttm = divs.filter { it.first > nowSec - 365L * 86400 }.sumOf { it.second }
        val yld = if (price > 0 && ttm > 0) ttm / price else null
        val thisYear = LocalDate.now().year
        val perYear = divs.groupBy { java.time.Instant.ofEpochSecond(it.first).atZone(java.time.ZoneOffset.UTC).year }
            .mapValues { (_, v) -> v.sumOf { it.second } }
        val years = (thisYear - 5 until thisYear).count { (perYear[it] ?: 0.0) > 0 }
        val first = perYear[thisYear - 5] ?: 0.0
        val last = perYear[thisYear - 1] ?: 0.0
        val growth = if (first > 0 && last > 0) Math.pow(last / first, 1.0 / 4.0) - 1 else null
        return Triple(yld, growth, years.toDouble())
    }

    /** Income funds take the valuation score of the fund they hold (GPIQ → QQQ, IAUI → gold). */
    internal fun applyProxies(rows: List<EtfRow>): List<EtfRow> {
        val by = rows.associateBy { it.sym }
        return rows.map { row ->
            val kind = FUND_DIVIDEND.firstOrNull { it.sym == row.sym }?.kind.orEmpty()
            val src = if (kind.startsWith("proxy:")) by[kind.removePrefix("proxy:")] else null
            if (src == null || src.valScore == null || row.price == null) row else row.copy(
                pe = src.pe, peRef = src.peRef, fund = src.fund, roe = src.roe, de = src.de, margin = src.margin, growth = src.growth,
                ema = src.ema, emaDist = src.emaDist, emaW = src.emaW, emaDistW = src.emaDistW, dca = src.dca, stage = src.stage,
                factors = src.factors, score = src.score, valScore = src.valScore, valParts = src.valParts, warn = src.warn,
                growthMed = src.growthMed, upShare = src.upShare, debtLabel = src.debtLabel, debt = src.debt, err = src.err
            )
        }
    }

    @Volatile var running = false
        private set

    /** Scans all 11 sector ETFs. Returns an error message, or null when everything succeeded. */
    /** Ready-made data built every 12 hours on GitHub Actions (.github/workflows/fund-data.yml). */
    private const val CLOUD_URL = "https://raw.githubusercontent.com/Artfart111/tree/fund-data/funds.json"
    private const val CLOUD_MAX_AGE = 36 * 3_600_000L

    private fun cloud(): Pair<String, FundScan>? = try {
        val conn = URL(CLOUD_URL + "?t=" + System.currentTimeMillis() / 60_000).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 30000
        try {
            if (conn.responseCode !in 200..299) null else {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                FundStore.parse(raw)?.takeIf { it.rows.isNotEmpty() }?.let { Pair(raw, it) }
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Downloads the cloud data first (seconds). Only when it is missing or older than 36 hours
     * does the phone scan Yahoo Finance itself (several minutes).
     */
    suspend fun scan(c: Context, progress: (String) -> Unit = {}): String? {
        val err = scanBase(c, progress)
        if (CustomStore.load(c).isNotEmpty()) {
            try { refreshCustom(c, progress) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
        return err
    }

    private val SECTOR_FUND = mapOf(
        "Technology" to "XLK", "Communication Services" to "XLC", "Consumer Cyclical" to "XLY", "Consumer Defensive" to "XLP",
        "Energy" to "XLE", "Financial Services" to "XLF", "Healthcare" to "XLV", "Industrials" to "XLI",
        "Basic Materials" to "XLB", "Real Estate" to "XLRE", "Utilities" to "XLU"
    )

    /** A pick the cloud scan already covers is shown with exactly that data, so it never disagrees with the main list. */
    private fun knownRow(p: CustomPick, rows: List<EtfRow>): EtfRow? {
        val row = if (p.isEtf) {
            rows.firstOrNull { it.sym == p.sym && it.parent != CUSTOM_PARENT && it.price != null }
                ?.let { it.copy(alt = "ETF", sector = p.name, intl = false, parent = CUSTOM_PARENT, peRef = if (it.valScore == null) null else it.peRef) }
        } else {
            rows.flatMap { it.holdings }.firstOrNull { it.sym == p.sym && it.quality != null && it.price != null }?.let { h ->
                EtfRow(
                    p.sym, "หุ้น", p.name, h.price, null, h.emaDist, h.upside, h.pe, h.roe, h.yld, null, null, emptyList(),
                    if (h.loss) "ปีล่าสุดขาดทุน จึงบอกถูกแพงไม่ได้" else if (h.valScore == null) NO_VALUATION else null,
                    de = h.de, margin = h.margin, growth = h.growth, fund = h.fund, peRef = if (h.valScore == null) null else h.peerPe,
                    parent = CUSTOM_PARENT, emaDistW = h.emaDistW, dca = h.dca, stage = h.stage, yldOnce = h.yldOnce, valScore = h.valScore, quality = h.quality, debtLabel = h.debtLabel, debt = h.debt, profits = h.profits
                )
            }
        }
        return row?.let { it.copy(score = it.scoreFor(false)) }
    }

    private suspend fun customRow(p: CustomPick, rows: List<EtfRow>): EtfRow {
        knownRow(p, rows)?.let { return it }
        val secRef = secRefOf(rows)
        var ref = secRef
        val row = if (p.isEtf) {
            // Stocks inside that the cloud knows keep their one score; only the rest is estimated on the phone.
            val known = rows.flatMap { it.holdings }.filter { it.quality != null }.associateBy { it.sym }
            val e = etf(SectorEtf(p.sym, "ETF", p.name, parent = CUSTOM_PARENT))
            val hs = e.holdings.map { h -> known[h.sym]?.copy(weight = h.weight) ?: h }
            val btc = if (p.sym == BITCOIN_FUND) rows.firstOrNull { it.sym == BITCOIN } else null
            e.copy(
                parent = CUSTOM_PARENT, sector = p.name, holdings = hs, fund = weighted(hs) { it.fund },
                valScore = btc?.valScore, factors = btc?.factors.orEmpty()
            )
        } else {
            var sector = ""
            val st = stock(p.sym, p.name, 0.0) { sector = it }
            // Judge a stock against its own industry's fund, so a REIT is not measured with a tech yardstick.
            ref = SECTOR_FUND[sector]?.let { f -> rows.firstOrNull { it.sym == f }?.pe } ?: secRef
            EtfRow(
                p.sym, "หุ้น", p.name, st.price, null, st.emaDist, st.upside, st.pe, st.roe, st.yld, null, null,
                emptyList(), if (st.price == null) "ดึงข้อมูลไม่สำเร็จ" else if (st.loss) "ปีล่าสุดขาดทุน จึงบอกถูกแพงไม่ได้" else null,
                de = st.de, margin = st.margin, growth = st.growth, fund = st.fund, parent = CUSTOM_PARENT, emaDistW = st.emaDistW, dca = st.dca, stage = st.stage, yldOnce = st.yldOnce,
                quality = st.quality, debtLabel = st.debtLabel, debt = st.debt, profits = st.profits
            )
        }
        return row.copy(peRef = ref).let { it.copy(score = it.scoreFor(false)) }
    }

    private fun secRefOf(rows: List<EtfRow>): Double? =
        FundScore.median(rows.filter { !it.other && !it.intl && it.parent.isEmpty() }.mapNotNull { it.pe })

    private val storeLock = Any()

    /** Runs [f] on up to four items at a time and keeps the order. */
    suspend fun <A, B> inParallel(items: List<A>, f: suspend (A) -> B): List<B> = coroutineScope {
        val gate = Semaphore(4)
        items.map { async { gate.withPermit { f(it) } } }.awaitAll()
    }

    private suspend fun rowOrError(p: CustomPick, rows: List<EtfRow>): EtfRow =
        try { customRow(p, rows) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            EtfRow(p.sym, if (p.isEtf) "ETF" else "หุ้น", p.name, null, null, null, null, null, null, null, null, null, emptyList(), "ดึงข้อมูลไม่สำเร็จ", parent = CUSTOM_PARENT)
        }

    /** Fetches every user-picked fund/stock and stores it with the rest of the scan (rows with parent CUSTOM). */
    suspend fun refreshCustom(c: Context, progress: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val base = FundStore.load(c) ?: return@withContext
        val kept = base.rows.filter { it.parent != CUSTOM_PARENT }
        val picks = CustomStore.load(c)
        val done = AtomicInteger()
        val out = inParallel(picks) { p ->
            val row = rowOrError(p, kept)
            progress("กำลังดึงที่เลือกเอง (${done.incrementAndGet()}/${picks.size})")
            row
        }
        synchronized(storeLock) {
            // picks may have been added or removed meanwhile
            val now = FundStore.load(c) ?: return@withContext
            val wanted = CustomStore.load(c).map { it.sym }.toSet()
            val fresh = out.map { it.sym }.toSet()
            FundStore.save(c, FundScan(now.rows.filter { it.parent != CUSTOM_PARENT || (it.sym in wanted && it.sym !in fresh) } + out.filter { it.sym in wanted }, now.at))
        }
    }

    /** Adds one pick: stores it and fetches just that row. Returns an error message or null. */
    suspend fun addCustom(c: Context, p: CustomPick): String? = withContext(Dispatchers.IO) {
        val cur = try { YF.currency(p.sym) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@withContext "ตรวจสอบสกุลเงินของ ${p.sym} ไม่ได้ ลองใหม่อีกครั้ง" }
        if (cur != "USD" && cur != "THB") return@withContext "${p.sym} ราคาเป็นสกุล ${cur.ifBlank { "ไม่ทราบ" }} เดโมรองรับแค่ USD และบาท"
        if (!CustomStore.add(c, p)) return@withContext if (CustomStore.load(c).size >= CUSTOM_MAX) "เลือกได้สูงสุด $CUSTOM_MAX ตัว" else "${p.sym} อยู่ในรายการแล้ว"
        val base = FundStore.load(c) ?: return@withContext null
        val row = rowOrError(p, base.rows.filter { it.parent != CUSTOM_PARENT })
        synchronized(storeLock) {
            val now = FundStore.load(c) ?: base
            FundStore.save(c, FundScan(now.rows.filter { it.sym != p.sym || it.parent != CUSTOM_PARENT } + row, now.at))
        }
        null
    }

    fun removeCustom(c: Context, sym: String) {
        synchronized(storeLock) {
            CustomStore.remove(c, sym)
            val base = FundStore.load(c) ?: return
            FundStore.save(c, FundScan(base.rows.filterNot { it.sym == sym && it.parent == CUSTOM_PARENT }, base.at))
        }
    }

    private suspend fun scanBase(c: Context, progress: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        if (running) return@withContext "กำลังดึงข้อมูลอยู่แล้ว"
        progress("กำลังโหลดข้อมูลล่าสุด…")
        val remote = cloud()
        if (remote != null) FundStore.markLooked(c)
        if (remote != null && System.currentTimeMillis() - remote.second.at < CLOUD_MAX_AGE && remote.second.rows.any { it.sym == "VYMI" }) {
            val local = FundStore.load(c)
            if (local == null || remote.second.at > local.at) FundStore.saveRaw(c, remote.first)
            return@withContext null
        }
        progress("ข้อมูลบนคลาวด์ยังไม่พร้อม กำลังดึงเองในเครื่อง…")
        running = true
        try {
            val out = ArrayList<EtfRow>()
            var fails = 0
            for ((i, s) in FUND_ALL.withIndex()) {
                progress("กำลังดึง ${s.sym} ${s.sector} (${i + 1}/${FUND_ALL.size})")
                try {
                    out.add(etf(s).copy(intl = s.intl, parent = s.parent))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fails++
                    out.add(EtfRow(s.sym, s.alt, s.sector, null, null, null, null, null, null, null, null, null, emptyList(), "ดึงข้อมูลไม่สำเร็จ", s.other, intl = s.intl, parent = s.parent))
                }
            }
            if (fails == FUND_ALL.size) return@withContext "เชื่อมต่อ Yahoo Finance ไม่ได้ ลองใหม่เมื่อมีอินเทอร์เน็ต"
            // Sector P/E is judged against the median of all 11 sectors, so it needs every sector first.
            val secRef = FundScore.median(out.filter { !it.other && !it.intl && it.parent.isEmpty() }.mapNotNull { it.pe })
            // Developed and emerging countries are judged against their own region's median P/E.
            val ctryRef = out.filter { it.parent.isNotEmpty() && it.parent != DIV_PARENT }.groupBy { it.alt }
                .mapValues { (_, v) -> FundScore.median(v.mapNotNull { it.pe }) }
            // Judging against 10 years of history is done in the cloud only. When the phone has to fetch prices itself,
            // keep the last known valuation (it moves slowly) and refresh everything else around it.
            val known = (FundStore.load(c)?.rows.orEmpty() + remote?.second?.rows.orEmpty()).filter { it.valScore != null }.associateBy { it.sym }
            val scored = out.map { row ->
                val old = known[row.sym]
                val oldStock = old?.holdings.orEmpty().associateBy { it.sym }
                val ref = if (row.parent.isNotEmpty() && row.parent != DIV_PARENT) ctryRef[row.alt] else secRef
                row.copy(
                    peRef = ref, valScore = old?.valScore, valParts = old?.valParts.orEmpty(), warn = old?.warn, factors = old?.factors.orEmpty(),
                    fund = old?.fund ?: row.fund, growthMed = old?.growthMed, upShare = old?.upShare,
                    debtLabel = old?.debtLabel, debt = old?.debt,
                    holdings = row.holdings.map { h ->
                        val o = oldStock[h.sym]
                        if (o == null) h else h.copy(
                            valScore = o.valScore, fund = o.fund ?: h.fund, quality = o.quality ?: h.quality, profits = o.profits.ifEmpty { h.profits },
                            debtLabel = o.debtLabel ?: h.debtLabel, debt = o.debt ?: h.debt,
                            loss = o.loss, peerPe = o.peerPe, peerGroup = o.peerGroup, pe = if (o.loss) null else o.pe ?: h.pe
                        )
                    },
                    err = row.err ?: if (old == null && FUND_ALL.none { it.sym == row.sym && it.isProxy() }) NO_VALUATION else null
                ).let { it.copy(score = it.scoreFor(false)) }
            }
            FundStore.save(c, FundScan(applyProxies(scored).sortedByDescending { it.score ?: -1.0 }, System.currentTimeMillis()))
            if (fails > 0) "บางกองดึงไม่สำเร็จ ($fails กอง)" else null
        } finally {
            running = false
        }
    }

    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<FundWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("funds", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

/** Refreshes the ETF ranking in the background about every 12 hours. */
class FundWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        FundScanner.scan(ctx)
        return Result.success()
    }
}

// ---------------------------------------------------------------- screen

private val F_BG = Tone.bg
private val F_CARD = Tone.card
private val F_INK = Tone.ink
private val F_MUTED = Tone.muted
private val F_LINE = Tone.line
private val F_BLUE_BG = Tone.raised
private val F_BLUE = Tone.accent
private val F_GREEN_BG = Tone.greenBg
private val F_GREEN = Tone.green
private val F_RED_BG = Tone.redBg
private val F_RED = Tone.red
private val F_ORANGE_BG = Tone.yellowBg
private val F_ORANGE = Tone.yellow
private val F_GRAY_BG = Tone.raised
private val F_GRAY = Tone.muted

private fun fPct(x: Double?): String =
    x?.let { (if (it >= 0) "+" else "−") + String.format(Locale.US, "%.1f%%", Math.abs(it * 100)) } ?: "–"
private fun fPlain(x: Double?): String = x?.let { String.format(Locale.US, "%.1f%%", it * 100) } ?: "–"
private fun fNum(x: Double?): String = x?.let { String.format(Locale.US, "%.1f", it) } ?: "–"
private fun fUsd(x: Double?): String = x?.let { "$" + String.format(Locale.US, "%,.2f", it) } ?: "–"
private fun fScore(x: Double?): String = x?.let { String.format(Locale.US, "%.0f", it) } ?: "–"
private fun fTime(t: Long): String =
    java.text.SimpleDateFormat("d MMM HH:mm", Locale("th", "TH")).format(java.util.Date(t))

class FundsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        darkEdgeToEdge()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = F_BG) {
                    Box(Modifier.systemBarsPadding()) { FundsRoot(this@FundsActivity) }
                }
            }
        }
    }
}

@Composable
fun FundsRoot(ctx: Context) {
    var scan by remember { mutableStateOf(FundStore.load(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var country by remember { mutableStateOf<String?>(null) }
    var chart by remember { mutableStateOf<Pair<String, String>?>(null) }
    var weekly by remember { mutableStateOf(FundStore.weekly(ctx)) }
    val setWeekly: (Boolean) -> Unit = { weekly = it; FundStore.setWeekly(ctx, it) }
    val scope = rememberCoroutineScope()

    val run: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                val err = FundScanner.scan(ctx) { msg -> status = msg }
                scan = FundStore.load(ctx)
                status = err
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (scan.needsRefresh() || FundStore.shouldLook(ctx)) run()
    }

    val all = scan?.rows ?: emptyList()
    val picked = open?.let { sym -> all.firstOrNull { it.sym == sym } }
    val parentRow = country?.let { sym -> all.firstOrNull { it.sym == sym } }
    val ch = chart
    androidx.compose.runtime.CompositionLocalProvider(LocalChart provides { s, t -> chart = Pair(s, t) }) {
        if (ch != null) {
            ChartScreen(ch.first, ch.second) { chart = null }
        } else if (picked != null) {
            val group = all.filter { it.other == picked.other && it.parent == picked.parent && (picked.parent.isEmpty() || it.alt == picked.alt) }
                .sortedByDescending { it.scoreFor(weekly) ?: -1.0 }
            BackHandler { open = null }
            FundDetail(picked, group.indexOf(picked) + 1, group.size, weekly) { open = null }
        } else if (parentRow != null) {
            BackHandler { country = null }
            CountryList(parentRow, all.filter { it.parent == parentRow.sym }, weekly, { country = null }) { open = it }
        } else {
            FundList(ctx, scan, busy, status, weekly, setWeekly, run, { scan = FundStore.load(ctx) }) { sym ->
                if (all.firstOrNull { it.sym == sym }?.intl == true) country = sym else open = sym
            }
        }
    }
}

/** Cheap / fair / dear from the valuation alone, without quality or trend. */
@Composable
private fun ValueTag(value: Double?, loss: Boolean = false, weak: Boolean = false) {
    val shown = value?.let { Math.round(it) }
    val (text, bg, fg) = when {
        loss -> Triple("ขาดทุน", F_RED_BG, F_RED)
        shown == null -> Triple("ข้อมูลไม่พอ", F_GRAY_BG, F_GRAY)
        weak -> Triple("ถูก ⚠", F_ORANGE_BG, F_ORANGE)
        shown >= FundScore.CHEAP -> Triple("ถูก", F_GREEN_BG, F_GREEN)
        shown >= FundScore.DEAR -> Triple("กลาง", F_ORANGE_BG, F_ORANGE)
        else -> Triple("แพง", F_RED_BG, F_RED)
    }
    Text(
        text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 11.sp,
        modifier = Modifier.padding(top = 3.dp).clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun ScoreCol(score: Double?, value: Double?, loss: Boolean = false, weak: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(fScore(score), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = F_INK)
        ValueTag(value, loss, weak)
    }
}

/** Marks a number whose meaning opens when tapped. */
internal fun tapLabel(label: String, open: Boolean) = label + if (open) "  ▴" else "  ⓘ"

@Composable
private fun Chevron() = Text("›", fontSize = 20.sp, color = F_MUTED, modifier = Modifier.padding(start = 8.dp))

/** The bar in words, for anyone who cannot tell the colours apart. */
private fun factorWord(f: Factor): String? = f.score?.takeIf { f.weight > 0 }?.let { Math.round(it) }?.let {
    val push = f.label.contains("แรงหนุน")
    if (it >= FundScore.CHEAP) (if (push) "หนุน" else "ถูก") else if (it >= FundScore.DEAR) "กลาง" else if (push) "ถ่วง" else "แพง"
}

@Composable
private fun FactorCard(f: Factor) {
    var open by remember(f.label) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
            .border(1.dp, F_LINE, RoundedCornerShape(14.dp)).clickable { open = !open }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(tapLabel(f.label + (if (f.weight > 0) " · " + String.format(Locale.US, "%.0f%%", f.weight * 100) else ""), open), fontSize = 13.sp, color = F_MUTED)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = F_INK, modifier = Modifier.weight(1f))
            factorWord(f)?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scoreColor(f.score ?: 0.0)) }
        }
        if (f.weight > 0) PowerBar(f.score, Modifier.padding(top = 8.dp, bottom = 2.dp))
        if (open) Text(f.hint, fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Business quality in one plain phrase, e.g. "พื้นฐานดี 63". */
private fun qualityWord(fund: Double?): String = when {
    fund == null -> "พื้นฐานไม่มีข้อมูล"
    Math.round(fund) >= 60 -> "พื้นฐานดี " + fScore(fund)
    Math.round(fund) >= FundScore.WEAK -> "พื้นฐานพอใช้ " + fScore(fund)
    else -> "พื้นฐานอ่อน " + fScore(fund)
}

/** One value of the profit record text, e.g. qualityPart("กำไรไม่ลด 5/8 ปี · …", "กำไรไม่ลด") = "5/8 ปี". */
private fun qualityPart(quality: String?, label: String): String? =
    quality?.split(" · ")?.firstOrNull { it.startsWith("$label ") }?.removePrefix("$label ")

@Composable
private fun WarnLines(err: String?, warn: String?, single: Boolean) {
    if (err != null) Text(err, fontSize = 11.sp, color = F_ORANGE)
    if (warn != null) Text("⚠ กำไรอาจพีค", fontSize = 11.sp, color = F_ORANGE)
    if (single) Text("วัดได้ตัวเดียว", fontSize = 11.sp, color = F_MUTED)
}

/** One number inside an opened stock card; its meaning shows when tapped. */
@Composable
private fun ExplainRow(label: String, value: String?, meaning: String, score: Double? = null) {
    if (value == null) return
    var open by remember(label) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tapLabel(label, open), fontSize = 13.sp, color = F_INK, modifier = Modifier.weight(1f).padding(end = 10.dp))
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
        }
        PowerBar(score, Modifier.padding(top = 5.dp), 6.dp)
        if (open) Text(meaning, fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A name in a list; its stage and DCA zone go on the line below. */
@Composable
private fun NameRow(name: String, stage: Int, dca: Boolean) {
    Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = F_INK, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Marks(stage, dca, Modifier.padding(vertical = 3.dp))
}

@Composable
private fun Marks(stage: Int, dca: Boolean, modifier: Modifier = Modifier) {
    if (stage !in 1..4 && !dca) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (stage in 1..4) Text(
            "Stage $stage", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = STAGE_COLORS[stage], maxLines = 1, softWrap = false,
            modifier = Modifier.border(1.dp, STAGE_COLORS[stage], RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 1.dp)
        )
        if (dca) DcaZoneTag()
    }
}

@Composable
private fun StockCard(h: StockRow, rank: Int, weekly: Boolean, peRef: Double?, open: Boolean, onToggle: () -> Unit) {
    val growth = qualityPart(h.quality, "โตสม่ำเสมอ")
    Column(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
            .border(1.dp, TAP_EDGE, RoundedCornerShape(14.dp)).clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$rank", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.width(26.dp))
            Column(Modifier.weight(1f)) {
                NameRow(h.sym + (if (open) "  ▴" else "  ▾"), h.stage, h.dca)
                Text(h.name, fontSize = 12.sp, color = F_MUTED, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (weakBargain(h.valuation(), h.fund)) Text("⚠ ถูกแต่" + qualityWord(h.fund), fontSize = 12.sp, color = F_ORANGE)
                else Text(qualityWord(h.fund), fontSize = 12.sp, color = F_INK)
                Text((if (growth != null) "กำไรโต $growth · " else "") + divText(h.yld, h.yldOnce), fontSize = 12.sp, color = F_INK)
                PowerBar(h.scoreFor(weekly), Modifier.padding(top = 6.dp, end = 12.dp))
            }
            ScoreCol(h.scoreFor(weekly), h.valuation(), h.loss, weakBargain(h.valuation(), h.fund))
            ChartBtn(h.sym, h.name)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(F_LINE))
            Text("ราคา", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.padding(top = 8.dp))
            ExplainRow("P/E", if (h.loss) "ไม่มี" else h.pe?.let { fNum(it) }, if (h.loss) "ปีล่าสุดขาดทุน จึงบอกถูกแพงไม่ได้" else (if (h.valuation() == null) "ประวัติกำไรไม่พอ จึงไม่บอกถูกแพง · " else "") + "ราคากี่เท่าของกำไรปกติต่อปี" + when {
                h.peerGroup != null -> " · กลางกลุ่ม" + h.peerGroup + " " + fNum(h.peerPe)
                peRef != null -> " · กลางในกอง " + fNum(peRef)
                h.valuation() != null -> " · เทียบกับอดีตของหุ้นเอง"
                else -> ""
            }, h.valuation())
            ExplainRow("ห่างจากเส้นระยะยาว", h.distFor(weekly)?.let { fPct(it) }, emaLabel(weekly, h.emaDistW != null) + " · ยิ่งบวกมาก ราคายิ่งวิ่งไปไกล" + (if (h.dca) "\nวงเขียว = อยู่ใน DCA Zone" else ""), FundScore.emaScore(h.distFor(weekly), weekly && h.emaDistW != null))
            Text("กำไร", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.padding(top = 8.dp))
            if (h.profits.size >= 2) ProfitChart(h.profits) else ExplainRow("ปีที่กำไรไม่ลด", qualityPart(h.quality, "กำไรไม่ลด"), "ยิ่งครบทุกปียิ่งสม่ำเสมอ", Bar.held(Bar.share(qualityPart(h.quality, "กำไรไม่ลด"))))
            ExplainRow("กำไรโตต่อปี", growth?.removeSuffix("/ปี"), "ระยะยาว ไม่พึ่งปีล่าสุด", Bar.growth(Bar.percent(growth)))
            if (h.profits.size < 2) ExplainRow("ปีที่แย่ที่สุด", qualityPart(h.quality, "แย่สุด"), "กำไรเปลี่ยนไปกี่ % ในปีนั้น", Bar.worst(Bar.percent(qualityPart(h.quality, "แย่สุด"))))
            ExplainRow("กำไรสุทธิ", h.margin?.let { fPlain(it) }, "รายได้ 100 บาท เหลือเป็นกำไรกี่บาท", Bar.margin(h.margin))
            Text("ความแข็งแรง", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.padding(top = 8.dp))
            ExplainRow(h.debtLabel ?: "หนี้/ทุน", h.debt ?: h.de?.let { String.format(Locale.US, "%.2f เท่า", it) } ?: "ไม่มีข้อมูล", debtMeaning(h.debtLabel), Bar.debt(h.debtLabel, h.debt, h.de))
            ExplainRow("สัดส่วนในกอง", h.weight.takeIf { it > 0 }?.let { fPlain(it) }, "กองนี้ถือหุ้นตัวนี้กี่ %")
        }
    }
}

/** Single measures on the same 0-100 scale as in scripts/quality.py, only for their bars. */
private object Bar {
    private fun of(x: Double?) = x?.let { it.coerceIn(0.0, 1.0) * 100 }
    private val number = Regex("-?[0-9]+(\\.[0-9]+)?")
    fun debt(label: String?, text: String?, de: Double?): Double? {
        if (text?.startsWith("ไม่มีหนี้") == true) return 100.0
        if (text == "ขาดทุน") return 0.0
        val v = text?.let { number.find(it)?.value?.toDoubleOrNull() }
        return when (label) {
            "ทุน/สินทรัพย์" -> of(v?.let { (it - 4) / 8 })
            "หนี้สุทธิ/กำไรเงินสด" -> of(v?.let { (5 - it) / 4 })
            else -> of((v ?: de)?.let { (2 - it) / 2 })
        }
    }
    fun margin(x: Double?) = of(x?.div(0.30))
    fun growth(x: Double?) = of(x?.div(0.15))
    fun roe(x: Double?) = of(x?.div(0.30))
    /** Shown only: 15% a year fills the bar. The dividend part of the score keeps its own scale (FundScore.divScore). */
    fun dividend(x: Double?) = of(x?.div(0.15))
    fun held(share: Double?) = of(share?.let { (it - 0.4) / 0.6 })
    fun worst(x: Double?) = of(x?.let { 1 + minOf(it, 0.0) / 0.4 })
    fun percent(text: String?): Double? = text?.replace("−", "-")?.let { number.find(it)?.value?.toDoubleOrNull() }?.div(100)
    fun share(text: String?): Double? = text?.let { Regex("([0-9]+)/([0-9]+)").find(it) }?.let { m -> m.groupValues[1].toDouble() / m.groupValues[2].toDouble().coerceAtLeast(1.0) }
}

private fun debtMeaning(label: String?): String = when (label) {
    "ทุน/สินทรัพย์" -> "เงินของธนาคารเอง · 8% ขึ้นไปถือว่าดี"
    "หนี้สุทธิ/กำไรเงินสด" -> "ใช้กำไรกี่ปีคืนหนี้หมด · ต่ำกว่า 3 ถือว่าดี"
    else -> "ต่ำกว่า 1 เท่าถือว่าดี"
}

/** First measure in words for the list rows, e.g. "P/E 17.2 (ปกติ 20.1)". */
private fun EtfRow.valueLine(): String = valParts.firstOrNull()?.takeIf { it.score != null }?.let { "P/E " + it.value } ?: ("P/E " + fNum(pe))

/** Section title that folds and unfolds its list when tapped. */
@Composable
private fun FoldHead(title: String, count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(F_GRAY_BG)
            .border(1.dp, TAP_EDGE, RoundedCornerShape(12.dp)).clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title + " ($count)", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = F_INK, modifier = Modifier.weight(1f))
        Text(if (open) "▴" else "▾", fontSize = 16.sp, color = F_INK)
    }
}

@Composable
private fun SectionHead(title: String, hint: String, score: Double? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = F_INK, modifier = Modifier.weight(1f))
        Text(hint, fontSize = 12.sp, color = F_MUTED)
    }
    PowerBar(score, Modifier.padding(bottom = 10.dp))
}

/** "ปันผล 3.1%": paid over the latest 12 months. */
private fun divText(y: Double?, once: Boolean): String =
    if (y == null) "ปันผล –" else if (y < 0.0005) "ไม่มีปันผล" else "ปันผล " + fPlain(y) + (if (once) " (มีจ่ายพิเศษ)" else "")

/** One ETF, index or coin in a list. */
@Composable
private fun FundRow(r: EtfRow, rank: Int, weekly: Boolean, onOpen: () -> Unit) {
    val macro = r.other || r.parent == DIV_PARENT
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
            .border(1.dp, TAP_EDGE, RoundedCornerShape(14.dp)).clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$rank", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.width(26.dp))
        Column(Modifier.weight(1f)) {
            NameRow(r.sector, r.stage, r.dca)
            Text(r.sym + " · " + (if (macro) fUsd(r.price) else r.alt), fontSize = 12.sp, color = F_MUTED)
            if (!r.other && (!macro || r.fund != null)) Text(qualityWord(r.fund) + (if (macro) "" else " · P/E " + fNum(r.shownPe())), fontSize = 12.sp, color = F_INK)
            Text(if (r.sym == BITCOIN) "ไม่มีปันผล" else divText(r.dyld ?: r.yld, r.yldOnce), fontSize = 12.sp, color = F_INK)
            WarnLines(r.err, r.warn, r.oneMeasure())
            PowerBar(r.scoreFor(weekly), Modifier.padding(top = 6.dp, end = 12.dp))
        }
        ScoreCol(r.scoreFor(weekly), r.valuation(), weak = weakBargain(r.valuation(), r.fund))
        ChartBtn(r.sym, r.sector)
        Chevron()
    }
}

/** Market, stage, DCA zone and score; folds into one line that says what is chosen. */
@Composable
private fun FilterPanel(f: ListFilter, found: Int, open: Boolean, onToggle: () -> Unit, onChange: (ListFilter) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(12.dp)).background(F_GRAY_BG)
            .border(1.dp, if (f.on) Tone.main else TAP_EDGE, RoundedCornerShape(12.dp))
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (f.on) "ตัวกรอง · เจอ $found ตัว" else "ตัวกรอง", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
                if (f.on) Text(f.text(), fontSize = 12.sp, color = F_MUTED)
            }
            Text(if (open) "▴" else "▾", fontSize = 16.sp, color = F_INK)
        }
        if (open) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterLine("ตลาด") { MARKETS.forEach { m -> ChartChip(m, m in f.markets) { onChange(f.copy(markets = if (m in f.markets) f.markets - m else f.markets + m)) } } }
            FilterLine("Stage") { (1..4).forEach { n -> ChartChip("$n", n in f.stages) { onChange(f.copy(stages = if (n in f.stages) f.stages - n else f.stages + n)) } } }
            FilterLine("จังหวะ") { ChartChip("DCA Zone", f.dca) { onChange(f.copy(dca = !f.dca)) } }
            var range by remember(f.low, f.high) { mutableStateOf(f.low.toFloat()..f.high.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("คะแนน", fontSize = 13.sp, color = F_MUTED, modifier = Modifier.width(56.dp))
                Text("${Math.round(range.start)} – ${Math.round(range.endInclusive)}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
            }
            RangeSlider(
                value = range, onValueChange = { range = it }, valueRange = 0f..100f, steps = 19,
                onValueChangeFinished = { onChange(f.copy(low = Math.round(range.start), high = Math.round(range.endInclusive))) }
            )
            if (f.on) AppButton({ onChange(ListFilter()) }) { Text("ล้างตัวกรอง") }
        }
    }
}

@Composable
private fun FilterLine(label: String, chips: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 13.sp, color = F_MUTED, modifier = Modifier.width(48.dp))
        chips()
    }
}

@Composable
private fun FundList(
    ctx: Context, scan: FundScan?, busy: Boolean, status: String?, weekly: Boolean, onWeekly: (Boolean) -> Unit,
    onRefresh: () -> Unit, onCustomChanged: () -> Unit, onOpen: (String) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var folded by remember { mutableStateOf(FundStore.folds(ctx)) }
    fun isOpen(k: String) = k !in folded
    fun toggle(k: String) {
        folded = if (k in folded) folded - k else folded + k
        FundStore.setFolds(ctx, folded)
    }
    val version = remember { AppUpdate.versionName(ctx) }
    var update by remember { mutableStateOf<AppUpdate.Release?>(null) }
    LaunchedEffect(Unit) { update = AppUpdate.newer(ctx) }
    val customRows = scan?.rows?.filter { it.parent == CUSTOM_PARENT } ?: emptyList()
    var market by remember { mutableStateOf<MarketScan?>(null) }
    var marketView by remember { mutableStateOf(1) } // Stage 1–4, or 0 for the DCA Zone
    var marketNote by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    val marketScope = rememberCoroutineScope()
    LaunchedEffect(busy) {
        if (market == null) market = withContext(Dispatchers.IO) { MarketStore.load(ctx) }
        if (!busy) withContext(Dispatchers.IO) { MarketStore.fetch(ctx) }?.let { market = it }
    }
    val marketRows = remember(market, marketView) { market?.rows.orEmpty().filter { if (marketView == 0) it.dca else it.stage == marketView } }
    var removing by remember { mutableStateOf<EtfRow?>(null) }
    removing?.let { r ->
        ConfirmDialog("เอา ${r.sym} ออก?", "เพิ่มกลับได้ภายหลัง", "เอาออก", danger = true, onClose = { removing = null }) {
            FundScanner.removeCustom(ctx, r.sym)
            onCustomChanged()
        }
    }
    var shots by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val pickShots = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { shots = it }
    if (shots.isNotEmpty()) ShotDialog(ctx, shots, customRows.map { it.sym }.toSet(), onClose = { shots = emptyList() }, onAdded = onCustomChanged)
    if (showAdd) AddCustomDialog(ctx, onClose = { showAdd = false }, onAdded = onCustomChanged)
    val rows = scan?.rows?.filter { !it.other && it.parent.isEmpty() }?.sortedByDescending { it.scoreFor(weekly) ?: -1.0 } ?: emptyList()
    val divRows = scan?.rows?.filter { it.parent == DIV_PARENT && it.sym !in DIV_HIDDEN }?.sortedByDescending { it.scoreFor(weekly) ?: -1.0 } ?: emptyList()
    val others = scan?.rows?.filter { it.other && it.parent.isEmpty() }?.sortedByDescending { it.scoreFor(weekly) ?: -1.0 } ?: emptyList()
    var filter by remember { mutableStateOf(FundStore.filter(ctx)) }
    fun setFilter(f: ListFilter) { filter = f; FundStore.setFilter(ctx, f) }
    val hits = remember(scan, weekly, filter) { if (filter.on) hitsOf(scan?.rows.orEmpty(), filter, weekly) else emptyList() }
    val found = remember(hits) { (hits.flatMap { h -> h.funds.map { it.sym } + h.stocks.map { it.sym } }).toSet().size }
    var openStock by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("สแกนกองทุน ETF", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = F_INK)
                    Text(
                        (if (scan != null) "ข้อมูล " + fTime(scan.at) else "ยังไม่มีข้อมูล") + " · แอป v" + version,
                        fontSize = 12.sp, color = F_MUTED
                    )
                }
                AppButton(onRefresh, enabled = !busy) { Text(if (busy) "กำลังโหลด…" else "↻ รีเฟรช") }
            }
            update?.let { u ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).background(F_BLUE_BG)
                        .padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("มีเวอร์ชันใหม่ 1.0.${u.number}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_BLUE, modifier = Modifier.weight(1f))
                    AppButton({ AppUpdate.open(ctx, u) }) { Text("โหลด") }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton({ ctx.startActivity(android.content.Intent(ctx, DemoActivity::class.java)) }, Modifier.weight(1f)) { Text("เดโมเทรด ›") }
                InfoButton("วิธีคิดคะแนน", SCORE_HELP, Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (weekly) "EMA200 รายสัปดาห์" else "EMA200 รายวัน", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
                }
                Switch(checked = weekly, onCheckedChange = onWeekly)
            }
            if (status != null) {
                Text(status, fontSize = 13.sp, color = F_MUTED, modifier = Modifier.padding(top = 6.dp))
            }
            if (rows.isEmpty() && busy) {
                Row(Modifier.fillMaxWidth().padding(32.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(color = Tone.main)
                }
                Text("ปกติไม่กี่วินาที ถ้านานกว่านั้นแอปกำลังดึงเอง ราว 5–8 นาที", fontSize = 12.sp, color = F_MUTED)
            }
        }
        if (scan != null) item { FilterPanel(filter, found, "filter" in folded, { toggle("filter") }, ::setFilter) }
        if (filter.on) {
            if (hits.isEmpty()) item { Text("ไม่มีตัวที่ผ่านทุกเงื่อนไข ลองลดเงื่อนไขลง", fontSize = 13.sp, color = F_MUTED, modifier = Modifier.padding(vertical = 14.dp)) }
            for (g in hits) {
                item(key = "h_" + g.key) { SectionHead(g.title + " (${g.size})", "") }
                items(g.funds, key = { "f_" + g.key + it.sym }) { r -> FundRow(r, g.funds.indexOf(r) + 1, weekly) { onOpen(r.sym) } }
                items(g.stocks, key = { "s_" + g.key + it.sym }) { h ->
                    val k = g.key + h.sym
                    StockCard(h, g.funds.size + g.stocks.indexOf(h) + 1, weekly, null, openStock == k) { openStock = if (openStock == k) null else k }
                }
            }
        }
        if (!filter.on) item {
            FoldHead("หุ้นและ ETF ที่เลือกเอง", customRows.size, isOpen("custom")) { toggle("custom") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(onClick = { showAdd = true }) { Text("+ เพิ่มหุ้น/ETF") }
                AppButton(onClick = { pickShots.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("+ จากภาพ") }
            }
            if (customRows.isEmpty() && isOpen("custom")) Text("ยังไม่มีรายการ", fontSize = 12.sp, color = F_MUTED)
        }
        items(if (isOpen("custom") && !filter.on) customRows.sortedByDescending { it.scoreFor(weekly) ?: -1.0 } else emptyList(), key = { "c_" + it.sym }) { r ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
                    .border(1.dp, TAP_EDGE, RoundedCornerShape(14.dp)).clickable { onOpen(r.sym) }.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    NameRow(r.sector, r.stage, r.dca)
                    Text(r.sym + " · " + r.alt + " · ราคา " + fUsd(r.price), fontSize = 12.sp, color = F_MUTED)
                    Text(qualityWord(r.fund) + " · P/E " + fNum(r.shownPe()), fontSize = 12.sp, color = F_INK)
                    Text(divText(r.dyld ?: r.yld, r.yldOnce), fontSize = 12.sp, color = F_INK)
                    WarnLines(r.err, r.warn, r.oneMeasure())
                    PowerBar(r.scoreFor(weekly), Modifier.padding(top = 6.dp, end = 12.dp))
                }
                ScoreCol(r.scoreFor(weekly), r.valuation(), weak = weakBargain(r.valuation(), r.fund))
                ChartBtn(r.sym, r.sector)
                AppButton(onClick = { removing = r }, danger = true, compact = true) { Text("✕") }
            }
        }
        if (rows.isNotEmpty() && !filter.on) {
            item {
                FoldHead("อันดับทุกอุตสาหกรรม", rows.size, isOpen("rank")) { toggle("rank") }
            }
            items(if (isOpen("rank")) rows else emptyList(), key = { it.sym }) { r ->
                FundRow(r, rows.indexOf(r) + 1, weekly) { onOpen(r.sym) }
            }
        }
        if (others.isNotEmpty() && !filter.on) {
            item { FoldHead("บิตคอยน์ ทองคำ พันธบัตร", others.size, isOpen("other")) { toggle("other") } }
            items(if (isOpen("other")) others else emptyList(), key = { it.sym }) { r ->
                FundRow(r, others.indexOf(r) + 1, weekly) { onOpen(r.sym) }
            }
        }
        if (divRows.isNotEmpty() && !filter.on) {
            item { FoldHead("ปันผล & Income", divRows.size, isOpen("div")) { toggle("div") } }
            items(if (isOpen("div")) divRows else emptyList(), key = { it.sym }) { r ->
                FundRow(r, divRows.indexOf(r) + 1, weekly) { onOpen(r.sym) }
            }
        }
        market?.takeIf { !filter.on }?.let { m ->
            item(key = "market") {
                FoldHead("ETF ทั้งตลาด US", m.rows.size, isOpen("market")) { toggle("market") }
                if (isOpen("market")) Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..4).forEach { n -> ChartChip("Stage $n", marketView == n) { marketView = n } }
                    }
                    ChartChip("DCA Zone", marketView == 0) { marketView = 0 }
                    Text(if (marketRows.isEmpty()) "ตอนนี้ไม่มีกองในกลุ่มนี้" else "${marketRows.size} กอง · ซื้อขายมากสุดขึ้นก่อน", fontSize = 12.sp, color = F_MUTED)
                    marketNote?.let { Text(it, fontSize = 12.sp, color = F_ORANGE) }
                }
            }
            items(if (isOpen("market")) marketRows else emptyList(), key = { "m_" + it.sym }) { r ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
                        .border(1.dp, TAP_EDGE, RoundedCornerShape(14.dp)).padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        NameRow(r.name, r.stage, r.dca)
                        Text(r.sym + " · ราคา " + fUsd(r.price), fontSize = 12.sp, color = F_MUTED)
                    }
                    ChartBtn(r.sym, r.name)
                    val has = customRows.any { it.sym == r.sym }
                    AppButton(onClick = {
                        adding = r.sym
                        marketScope.launch {
                            marketNote = FundScanner.addCustom(ctx, CustomPick(r.sym, r.name, true))
                            adding = null
                            onCustomChanged()
                        }
                    }, enabled = !has && adding == null, compact = true) { Text(if (has) "✓" else if (adding == r.sym) "…" else "+") }
                }
            }
        }
        item {
            Text("ไม่ใช่คำแนะนำการลงทุน", fontSize = 11.sp, color = F_MUTED, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

/** The scoring rules, shown by the ⓘ button. Same numbers as FundScore, scripts/fund_scan.py and scripts/valuation.py. */
private val SCORE_HELP = listOf(
    "คะแนนรวม" to "ถูกแพง 60 · พื้นฐาน 25 · EMA200 15\nกองปันผล: ถูกแพง 45 · พื้นฐาน 20 · ปันผล 20 · EMA200 15",
    "หลอดสี" to "ยาวและเขียว = ดี (60 ขึ้นไป) · เหลือง = กลาง · สั้นและแดง = แย่ (ต่ำกว่า 40)\nตัวที่ไม่มีหลอด = ไม่ใช้คิดคะแนน\nอัตราปันผล: เต็มหลอดที่ 15%",
    "ป้าย" to "ดูจากความถูกแพงอย่างเดียว เทียบอดีตของตัวเอง\nถูก = 60 ขึ้นไป · แพง = ต่ำกว่า 40\nถูก ⚠ = ราคาถูกแต่พื้นฐานอ่อน",
    "วงเขียว ○ = DCA Zone" to "แท่งสัปดาห์นี้หรือสัปดาห์ก่อนแตะเส้น EMA200 สัปดาห์ และราคายังห่างเส้นไม่เกิน 5%\nบอกจังหวะทยอยซื้อเท่านั้น ไม่ใช้คิดคะแนน แตะแล้วลงต่อก็มี",
    "ป้าย Stage" to "1 สร้างฐาน · 2 ขาขึ้น · 3 เริ่มอ่อนแรง · 4 ขาลง\nไม่ใช้คิดคะแนน และ Stage 4 ไม่ใช่สัญญาณขาย",
    "ตัวกรอง" to "ต้องผ่านทุกเงื่อนไขที่เลือก คะแนน = คะแนนรวม\nหุ้นต่างประเทศแสดงแค่ประเทศ เมื่อ ETF ของประเทศนั้นผ่าน",
    "ปันผล" to "ที่จ่ายจริง 12 เดือนล่าสุด ÷ ราคาวันนี้\nมีจ่ายพิเศษ = ปีนี้มีก้อนใหญ่ครั้งเดียว ปีหน้าอาจไม่ได้เท่านี้\nSET50 = เฉลี่ยจากหุ้น 15 ตัว",
    "กองทั่วไป" to "P/E ปีนี้ 40 · กำไรเฉลี่ย 5 ปี 40 · P/E ล่วงหน้า 20",
    "พลังงาน วัสดุ" to "P/E 40 · กำไรเฉลี่ย 5 ปี 60",
    "สาธารณูปโภค อสังหาฯ" to "P/E 30 · ปันผล 40 · ปันผลเทียบพันธบัตร 30",
    "ต่างประเทศ กองปันผล" to "P/E 50 · ปันผล 50\nแต่ละประเทศใช้ ETF ตัวแทนของประเทศนั้น",
    "หุ้นรายตัว" to "เทียบอดีตตัวเอง 70 · เทียบกลุ่มเดียวกัน 30\nหุ้นต่างประเทศเทียบอดีตตัวเองอย่างเดียว",
    "บิตคอยน์ ทอง พันธบัตร" to "บิตคอยน์: ราคาเทียบเส้น 200 สัปดาห์\nทอง: ราคาหลังหักเงินเฟ้อ มองระยะ 10 ปี\nพันธบัตร: ดอกเบี้ยหลังหักเงินเฟ้อ\nคะแนนกลุ่มนี้ดึงเข้าหา 50 ครึ่งหนึ่ง เพราะทำนายได้ไม่แน่นอน",
    "กราฟกำไรรายปี" to "มีในหุ้นรายตัว บอกทิศทาง ไม่ใช้คิดคะแนน\n⚠ อาจใกล้พีค = กำไรล่าสุดเกิน 2 เท่าของค่าเฉลี่ย 4 ปีก่อนหน้า\nกำไรต่อหุ้นมักไม่รวมรายการพิเศษ จึงอาจต่างจากกำไรสุทธิ\nหุ้นที่เลือกเองนอกหน้าหลักมีงบราว 4 ปี",
    "พื้นฐาน" to "กำไรสม่ำเสมอ 35 · โตต่อเนื่อง 25 · อัตรากำไร 20 · ROE 10 · หนี้ 10",
    "สวิตช์ EMA200" to "เปิด = รายสัปดาห์ เหมาะกับถือยาว · ปิด = รายวัน\nตัวที่ข้อมูลรายสัปดาห์ไม่พอใช้รายวันแทน",
    "GPIQ และ IAUI" to "ใช้ความถูกแพงของ QQQ และทองคำ",
    "+ จากภาพ" to "แคปหน้าพอร์ตแล้วเลือกรูป แอปอ่านเฉพาะชื่อหุ้น ไม่เก็บยอดเงิน\nอ่านในเครื่อง ไม่ส่งรูปออกไปไหน",
    "ETF ทั้งตลาด US" to "ประวัติ 4 ปีขึ้นไป ซื้อขายเกิน 5 ล้านดอลลาร์ต่อวัน\nไม่รวมกองทวีคูณ กองผกผัน และกองพักเงินที่ราคาแทบไม่ขยับ\nไม่มีคะแนน กด + แล้วจะเห็นคะแนนในรายการที่เลือกเอง",
    "ตัวที่เลือกเอง" to "ถ้าอยู่ในหน้าหลักใช้คะแนนเดียวกัน ถ้าไม่อยู่เป็นค่าประมาณ",
    "ข้อควรรู้" to "คะแนนบอกว่าถูกหรือแพงเทียบอดีต ไม่ได้ทำนายว่าราคาจะขึ้น โดยเฉพาะหุ้นรายตัว",
    "ข้อมูล" to "Yahoo Finance · กระทรวงการคลังสหรัฐฯ · BLS · Coin Metrics อัปเดตทุก 12 ชั่วโมง อาจล่าช้าหรือไม่ครบ"
)

/** One symbol read from a screenshot; [hit] is what Yahoo knows by that name. */
private data class ShotPick(val read: String, val hit: YF.SearchHit?, val on: Boolean)

/** The symbol itself on Yahoo, US first, then the Thai exchange. */
private fun lookUp(sym: String): YF.SearchHit? {
    val hits = YF.search(sym)
    return hits.firstOrNull { it.sym == sym } ?: hits.firstOrNull { it.sym == "$sym.BK" } ?: YF.search("$sym.BK").firstOrNull { it.sym == "$sym.BK" }
}

/** Shows what was read from the screenshots, to check before adding. */
@Composable
private fun ShotDialog(ctx: Context, shots: List<Uri>, have: Set<String>, onClose: () -> Unit, onAdded: () -> Unit) {
    var picks by remember { mutableStateOf<List<ShotPick>>(emptyList()) }
    var message by remember { mutableStateOf<String?>("กำลังอ่านภาพ…") }
    var busy by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(shots) {
        try {
            val found = withContext(Dispatchers.IO) { ShotReader.read(ctx, shots) }.take(CUSTOM_MAX)
            var offline = false
            var done = 0
            val hits = FundScanner.inParallel(found) { f ->
                val hit = try { withContext(Dispatchers.IO) { lookUp(f.sym) } } catch (e: CancellationException) { throw e } catch (e: Exception) { offline = true; null }
                message = "กำลังเช็กชื่อ ${++done}/${found.size}…"
                hit
            }
            for ((i, f) in found.withIndex()) {
                val hit = hits[i]
                // words outside the column of symbols that Yahoo does not know are not worth showing
                if ((hit != null || f.sure) && picks.none { it.hit != null && it.hit.sym == hit?.sym }) picks = picks + ShotPick(f.sym, hit, f.sure && hit != null && hit.sym !in have)
            }
            message = if (picks.isEmpty()) "ไม่พบชื่อหุ้นในภาพ ลองแคปหน้าที่เห็นชื่อย่อ เช่น VOO" else if (offline) "บางตัวเช็กชื่อไม่ได้ ลองใหม่ภายหลัง" else null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { message = "อ่านภาพไม่สำเร็จ ลองใหม่อีกครั้ง" }
        busy = false
    }
    val chosen = picks.filter { it.on && it.hit != null }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("หุ้นที่อ่านได้") },
        dismissButton = { AppButton(onClose, enabled = !busy) { Text("ปิด") } },
        confirmButton = {
            AppButton({
                busy = true
                editing = null
                scope.launch {
                    var done = 0
                    message = "กำลังเพิ่ม 0/${chosen.size}…"
                    val failed = FundScanner.inParallel(chosen) { p ->
                        val err = FundScanner.addCustom(ctx, CustomPick(p.hit!!.sym, p.hit.name, p.hit.isEtf))
                        message = "กำลังเพิ่ม ${++done}/${chosen.size}…"
                        err
                    }.filterNotNull()
                    onAdded()
                    busy = false
                    if (failed.isEmpty()) onClose() else {
                        message = failed.distinct().joinToString("\n")
                        picks = picks.map { it.copy(on = false) }
                    }
                }
            }, enabled = !busy && chosen.isNotEmpty()) { Text("เพิ่ม ${chosen.size} ตัว") }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                message?.let { Text(it, fontSize = 13.sp, color = F_MUTED) }
                for (p in picks) {
                    val old = p.hit != null && p.hit.sym in have
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(p.on, { v -> picks = picks.map { if (it.read == p.read) it.copy(on = v) else it } }, enabled = !busy && p.hit != null && !old)
                        Column(Modifier.weight(1f)) {
                            Text(p.hit?.sym ?: p.read, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
                            Text(
                                if (old) "มีในรายการแล้ว" else p.hit?.let { (if (it.isEtf) "ETF · " else "หุ้น · ") + it.name } ?: "ไม่พบชื่อนี้ กดแก้",
                                fontSize = 12.sp, color = if (p.hit == null) F_ORANGE else F_MUTED, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        AppButton({ editing = if (editing == p.read) null else p.read; typed = p.hit?.sym ?: p.read }, enabled = !busy, compact = true) { Text("แก้") }
                    }
                    if (editing == p.read) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(typed, { typed = it.uppercase().trim() }, singleLine = true, modifier = Modifier.weight(1f))
                        AppButton({
                            busy = true
                            scope.launch {
                                val hit = try { withContext(Dispatchers.IO) { lookUp(typed) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                                if (hit == null) message = "ไม่พบ $typed" else {
                                    message = null
                                    picks = picks.map { if (it.read == p.read) it.copy(hit = hit, on = hit.sym !in have) else it }.distinctBy { it.hit?.sym ?: it.read }
                                    editing = null
                                }
                                busy = false
                            }
                        }, enabled = !busy && typed.isNotBlank(), compact = true) { Text("ตกลง") }
                    }
                }
            }
        }
    )
}

@Composable
private fun AddCustomDialog(ctx: Context, onClose: () -> Unit, onAdded: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<YF.SearchHit>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(query) {
        if (query.trim().length < 2) { hits = emptyList(); return@LaunchedEffect }
        delay(450)
        message = "กำลังค้นหา…"
        try {
            hits = withContext(Dispatchers.IO) { YF.search(query) }
            message = if (hits.isEmpty()) "ไม่พบ (รองรับเฉพาะหุ้น/ETF ในตลาดสหรัฐฯ และ SET)" else null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            message = "ค้นหาไม่สำเร็จ ลองใหม่อีกครั้ง"
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        confirmButton = { AppButton(onClick = onClose, enabled = !busy) { Text("ปิด") } },
        title = { Text("เพิ่มหุ้น/ETF") },
        text = {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, enabled = !busy,
                    label = { Text("ชื่อหรือสัญลักษณ์ เช่น IHAK") }
                )
                if (message != null) Text(message.orEmpty(), fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 6.dp))
                for (h in hits.take(8)) {
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            busy = true
                            message = "กำลังดึงข้อมูล ${h.sym}…"
                            scope.launch {
                                val err = FundScanner.addCustom(ctx, CustomPick(h.sym, h.name, h.isEtf))
                                busy = false
                                if (err == null) { onAdded(); onClose() } else message = err
                            }
                        }.padding(vertical = 8.dp)
                    ) {
                        Text(h.sym + " · " + (if (h.isEtf) "ETF" else "หุ้น") + (if (h.exchange.isNotBlank()) " · " + h.exchange else ""), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = F_INK)
                        Text(h.name, fontSize = 12.sp, color = F_MUTED, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    )
}

@Composable
private fun Metric(label: String, value: String, hint: String, modifier: Modifier, score: Double? = null) {
    var open by remember(label) { mutableStateOf(false) }
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(F_CARD).border(1.dp, F_LINE, RoundedCornerShape(14.dp))
            .clickable { open = !open }.padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(tapLabel(label, open), fontSize = 12.sp, color = F_MUTED)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = F_INK)
        PowerBar(score, Modifier.padding(top = 6.dp, bottom = 2.dp))
        if (open) Text(hint, fontSize = 12.sp, color = F_MUTED)
    }
}

@Composable
private fun MetricRow(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        a(Modifier.weight(1f))
        b(Modifier.weight(1f))
    }
}

@Composable
private fun FundDetail(r: EtfRow, rank: Int, total: Int, weekly: Boolean, onBack: () -> Unit) {
    val holdRef = FundScore.median(r.holdings.mapNotNull { it.pe })
    val holds = r.holdings.sortedByDescending { it.scoreFor(weekly) ?: -1.0 }
    val wUsed = r.weeklyUsed(weekly)
    var more by remember(r.sym) { mutableStateOf(false) }
    var openStock by remember(r.sym) { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppButton(onBack) { Text("‹ กลับ") }
                Spacer(Modifier.weight(1f))
                ChartBtn(r.sym, r.sector)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.sym, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = F_INK)
                Marks(r.stage, r.dca, Modifier.padding(start = 10.dp))
            }
            Text(
                when {
                    r.parent == CUSTOM_PARENT -> "เลือกเอง · " + r.alt
                    r.parent == DIV_PARENT -> r.sector + " · " + r.alt
                    r.parent.isNotEmpty() -> "ประเทศ" + r.sector + " · " + r.alt
                    r.other || r.intl -> r.sector + " · ทางเลือก " + r.alt
                    else -> "กลุ่ม" + r.sector + " · ทางเลือก " + r.alt
                },
                fontSize = 14.sp, color = F_MUTED
            )
            ValueTag(r.valuation(), weak = weakBargain(r.valuation(), r.fund))
            Text("อันดับ $rank จาก $total · คะแนนรวม " + fScore(r.scoreFor(weekly)) + "/100", fontSize = 13.sp, color = F_BLUE, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            PowerBar(r.scoreFor(weekly), Modifier.padding(top = 8.dp), 14.dp)
            if (r.err != null) Text(r.err, fontSize = 12.sp, color = F_ORANGE, modifier = Modifier.padding(top = 4.dp))
            if (r.warn != null) Text("⚠ " + r.warn, fontSize = 12.sp, color = F_ORANGE, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(F_CARD).padding(16.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text((if (wUsed) "ราคาเทียบเส้น EMA 200 สัปดาห์" else "ราคาเทียบเส้น EMA 200 วัน") + if (r.countsEma()) " · 15%" else "", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK, modifier = Modifier.weight(1f))
                    Text(fPct(r.distFor(weekly)), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = F_INK)
                }
                if (r.countsEma()) PowerBar(FundScore.emaScore(r.distFor(weekly), wUsed), Modifier.padding(top = 8.dp, bottom = 2.dp))
                Text("ราคา " + fUsd(r.price) + " · EMA200 " + fUsd(if (wUsed) r.emaW else r.ema), fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 4.dp))
                if (weekly && !wUsed) Text("ใช้รายวันแทน ข้อมูลรายสัปดาห์ไม่พอ", fontSize = 12.sp, color = F_ORANGE)
            }
            if (r.other) {
                SectionHead("ตัวชี้วัดความถูกแพง", "น้ำหนักในคะแนนรวม")
                r.factors.filter { it.weight > 0 }.forEach { FactorCard(it) }
                AppButton({ more = !more }) { Text(if (more) "ซ่อน ▴" else "ดูเพิ่มเติม ▾") }
                if (more) {
                    Text("ดูประกอบ ไม่คิดคะแนน", fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(vertical = 8.dp))
                    r.factors.filter { it.weight <= 0 }.forEach { FactorCard(it) }
                    MetricRow({ Metric("อัตราปันผล", fPlain(r.yld), "จ่ายจริง 12 เดือนล่าสุด", it) }, { Metric("ค่าธรรมเนียม", fPlain(r.expense), "ต่อปี", it) })
                }
            } else {
                SectionHead("พื้นฐานงบการเงิน", "คะแนน " + fScore(r.fund) + "/100", r.fund)
                MetricRow({
                    Metric(r.debtLabel ?: "หนี้/ทุน", r.debt ?: r.de?.let { String.format(Locale.US, "%.2f เท่า", it) } ?: "ไม่มีข้อมูล", when (r.debtLabel) {
                        "ทุน/สินทรัพย์" -> "ธนาคาร: 8% ขึ้นไปถือว่าดี"
                        "หนี้สุทธิ/กำไรเงินสด" -> "ต่ำกว่า 3 เท่าถือว่าดี"
                        else -> "ต่ำกว่า 1 เท่าถือว่าดี"
                    }, it, Bar.debt(r.debtLabel, r.debt, r.de))
                }, { Metric("อัตรากำไรสุทธิ", fPlain(r.margin), "ยิ่งสูงและไม่ลดยิ่งดี", it, Bar.margin(r.margin)) })
                if (r.profits.size >= 2) ProfitChart(r.profits, Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD).border(1.dp, F_LINE, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp))
                if (r.growthMed != null || r.upShare != null) MetricRow(
                    { Metric("กำไรโตต่อปี", fPct(r.growthMed), "ราว 8 ปี ไม่นับปีที่พุ่งผิดปกติ", it, Bar.growth(r.growthMed)) },
                    { Metric("ปีที่กำไรไม่ลด", r.upShare?.let { v -> String.format(Locale.US, "%.0f%%", v * 100) } ?: "–", "ยิ่งใกล้ 100% ยิ่งสม่ำเสมอ", it, Bar.held(r.upShare)) }
                )
                MetricRow({ Metric("ROE", fPlain(r.roe), "กำไรต่อเงินของผู้ถือหุ้น · ดีถ้า 15% ขึ้นไป", it, Bar.roe(r.roe)) }, { Metric("อัตราปันผล", fPlain(r.dyld ?: r.yld), (if (r.sym == "SET50") "เฉลี่ยจากหุ้น 15 ตัว" else if (r.yldOnce) "12 เดือนล่าสุด มีจ่ายพิเศษก้อนใหญ่" else "จ่ายจริง 12 เดือนล่าสุด") + " · หลอดเต็มที่ 15%", it, Bar.dividend(r.dyld ?: r.yld)) })
                AppButton({ more = !more }) { Text(if (more) "ซ่อน ▴" else "ดูเพิ่มเติม ▾") }
                if (more) {
                    Text("ดูประกอบ ไม่คิดคะแนน", fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(vertical = 8.dp))
                    MetricRow({ Metric("P/E ทั้งกอง", fNum(r.pe), "จากหุ้นทุกตัวในกอง", it) }, { Metric(if (r.parent == CUSTOM_PARENT) "P/E กลุ่มอ้างอิง" else if (r.parent.isNotEmpty() && r.parent != DIV_PARENT) "P/E กลางประเทศ" + r.alt else "P/E กลาง 11 กลุ่มสหรัฐฯ", fNum(r.peRef), if (r.parent == CUSTOM_PARENT) "ต่ำกว่านี้ = ถูกกว่า" else "ไว้เทียบ", it) })
                    MetricRow({ Metric("กำไรปีล่าสุด", fPct(r.growth), "เทียบปีก่อน", it) }, { Metric("ค่าธรรมเนียม", fPlain(r.expense), "ต่อปี", it) })
                }
                SectionHead(if (r.holdings.isEmpty()) "หุ้นในกอง" else "หุ้นท็อป ${r.holdings.size} ในกอง", "")
                if (r.holdings.isEmpty()) Text("ยังไม่มีรายชื่อหุ้น ลองรีเฟรชอีกครั้งภายหลัง", fontSize = 13.sp, color = F_MUTED)
            }
        }
        items(holds) { h ->
            StockCard(h, holds.indexOf(h) + 1, weekly, holdRef.takeIf { r.parent == CUSTOM_PARENT && r.valScore == null }, openStock == h.sym) { openStock = if (openStock == h.sym) null else h.sym }
        }
    }
}

@Composable
private fun CountryList(parent: EtfRow, countries: List<EtfRow>, weekly: Boolean, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val regions = listOf("พัฒนาแล้ว", "ตลาดเกิดใหม่").map { reg ->
        Pair(reg, countries.filter { it.alt == reg }.sortedByDescending { it.scoreFor(weekly) ?: -1.0 })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            AppButton(onBack) { Text("‹ กลับ") }
            Text(parent.sector, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = F_INK)
            Text(parent.sym + " · ทางเลือก " + parent.alt + " · คะแนนรวม " + fScore(parent.scoreFor(weekly)) + "/100", fontSize = 13.sp, color = F_MUTED)
            Text(
                emaLabel(weekly, parent.emaDistW != null) + " " + fPct(parent.distFor(weekly)) + " · " + parent.valueLine(),
                fontSize = 13.sp, color = F_MUTED
            )
            AppButton({ onOpen(parent.sym) }) { Text("ดูหุ้นท็อป " + (if (parent.holdings.isEmpty()) "" else "${parent.holdings.size} ") + "ของทั้งกอง " + parent.sym + " ›") }
            if (countries.isEmpty()) Text("ยังไม่มีข้อมูลประเทศ แตะรีเฟรชในหน้าหลัก", fontSize = 13.sp, color = F_MUTED)
        }
        regions.forEach { (reg, rows) ->
        if (rows.isNotEmpty()) item(key = "head-$reg") {
            SectionHead(if (reg == "พัฒนาแล้ว") "ประเทศพัฒนาแล้ว" else "ตลาดเกิดใหม่", "")
        }
        items(rows, key = { it.sym }) { r ->
            FundRow(r, rows.indexOf(r) + 1, weekly) { onOpen(r.sym) }
        }
        }
    }
}
