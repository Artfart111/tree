package app.portfoliotree

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal object DemoMarket {
    private val newYork = ZoneId.of("America/New_York")
    private val requests = Semaphore(6)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, DemoChart>>()
    private const val cacheMs = 4 * 60_000L

    fun today(): LocalDate = LocalDate.now(newYork)

    fun completedDay(): LocalDate {
        val now = ZonedDateTime.now(newYork)
        return if (now.toLocalTime() < LocalTime.of(16, 30)) now.toLocalDate().minusDays(1) else now.toLocalDate()
    }

    private fun parseChart(symbol: String): DemoChart {
        val root = YF.chart(symbol, "2y", "1d", "&events=div%7Csplits")
        val meta = root.getJSONObject("meta")
        val zone = ZoneId.of(meta.optString("exchangeTimezoneName", "UTC"))
        fun date(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(zone).toLocalDate()
        val time = root.getJSONArray("timestamp")
        val close = root.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val bars = sortedMapOf<LocalDate, Double>()
        for (index in 0 until minOf(time.length(), close.length())) {
            close.optDouble(index).takeIf { it.isFinite() && it > 0 }?.let { bars[date(time.getLong(index))] = it }
        }
        if (bars.isEmpty()) throw ApiException("yahoo: empty chart")
        val last = bars.lastKey()
        val quoteDay = meta.optLong("regularMarketTime", 0L).takeIf { it > 0 }?.let(::date) ?: last
        val quote = meta.optDouble("regularMarketPrice").takeIf { it.isFinite() && it > 0 } ?: bars.getValue(last)
        val splits = mutableMapOf<LocalDate, Double>()
        val events = root.optJSONObject("events")?.optJSONObject("splits")
        events?.keys()?.forEach { key ->
            val split = events.getJSONObject(key)
            val ratio = split.optDouble("numerator") / split.optDouble("denominator")
            val timestamp = split.optLong("date")
            if (ratio.isFinite() && ratio > 0 && timestamp > 0) {
                val day = date(timestamp)
                splits[day] = (splits[day] ?: 1.0) * ratio
            }
        }
        val dividends = mutableMapOf<LocalDate, Double>()
        root.optJSONObject("events")?.optJSONObject("dividends")?.let { d ->
            d.keys().forEach { key ->
                val o = d.optJSONObject(key) ?: return@forEach
                val amount = o.optDouble("amount")
                val timestamp = o.optLong("date")
                if (amount.isFinite() && amount > 0 && timestamp > 0) {
                    val day = date(timestamp)
                    dividends[day] = (dividends[day] ?: 0.0) + amount
                }
            }
        }
        val currency = meta.optString("currency").trim()
        return DemoChart(bars, quoteDay, quote, currency, splits, dividends)
    }

    private suspend fun chart(symbol: String): DemoChart? = withContext(Dispatchers.IO) {
        fun cached() = cache[symbol]?.takeIf { System.currentTimeMillis() - it.first < cacheMs }?.second
        cached() ?: requests.withPermit {
            cached() ?: attempt { parseChart(symbol) }?.also { cache[symbol] = System.currentTimeMillis() to it }
        }
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun charts(symbols: Collection<String>): Map<String, DemoChart> = coroutineScope {
        symbols.distinct().map { symbol -> async { chart(symbol)?.let { symbol to it } } }.awaitAll().filterNotNull().toMap()
    }

    suspend fun regime(): DemoRegime = coroutineScope {
        val yields = async(Dispatchers.IO) {
            attempt { Fred.datedSeries("DFII10", today().minusDays(100).toString()) }.orEmpty()
        }
        val charts = charts(demoRegions + FUND_SECTORS.map { it.sym } + "^VIX")
        demoRegime(charts, yields.await(), completedDay())
    }

    private suspend fun usdRate(currency: String): DemoChart? {
        if (currency.isBlank()) return null
        val pence = currency == "GBp" || currency == "GBX"
        val unit = if (pence) 100 else 1
        val major = if (pence) "GBP" else currency
        val direct = chart("${major}USD=X")
        val result = direct ?: chart("USD${major}=X") ?: chart("${major}=X") ?: return null
        fun rate(value: Double) = if (direct == null) 1.0 / value / unit else value / unit
        return result.copy(closes = result.closes.mapValues { rate(it.value) }, quote = rate(result.quote), currency = "USD")
    }

    suspend fun prices(symbols: Collection<String>): DemoPrices = coroutineScope {
        val values = charts(symbols.filterNot { it == DEMO_CASH } + "VOO")
        val currencies = values.values.map { it.currency }.distinct().filterNot { it == "USD" }
        val fx = currencies.map { currency -> async { usdRate(currency)?.let { currency to it } } }
            .awaitAll().filterNotNull().toMap()
        DemoPrices(values, fx)
    }
}

internal data class DemoSelection(val mode: DemoMode, val style: DemoStyle)

internal object DemoStore {
    private const val RESUME_MODE = "resume_mode"
    private const val RESUME_STYLE = "resume_style"
    private const val DRAFT_AMOUNT = "draft_amount_thb"

    fun selection(ctx: Context): DemoSelection? {
        val storage = prefs(ctx)
        val mode = DemoMode.entries.firstOrNull { it.name == storage.getString(RESUME_MODE, null) }
        val style = DemoStyle.entries.firstOrNull { it.name == storage.getString(RESUME_STYLE, null) }
        if (mode != null && style != null && load(ctx, mode, style) != null) return DemoSelection(mode, style)

        // Earlier versions stored runs without recording which one was on screen.
        val selections = DemoMode.entries.flatMap { option ->
            DemoStyle.entries.map { DemoSelection(option, it) }
        }
        val latestRun = selections.mapNotNull { selection ->
            load(ctx, selection.mode, selection.style)?.let { selection to it.started }
        }.maxByOrNull { it.second }?.first
        return latestRun ?: DemoMode.entries.mapNotNull { option ->
            loadPreviousStockRuns(ctx, option).maxOfOrNull { it.started }?.let { DemoSelection(option, DemoStyle.STOCKS) to it }
        }.maxByOrNull { it.second }?.first
    }

    fun rememberRun(ctx: Context, mode: DemoMode, style: DemoStyle) {
        if (load(ctx, mode, style) != null) prefs(ctx).edit().resume(mode, style).apply()
    }

    fun draftAmount(ctx: Context): String = prefs(ctx).getString(DRAFT_AMOUNT, "").orEmpty()

    fun saveDraftAmount(ctx: Context, amount: String) {
        prefs(ctx).edit().putString(DRAFT_AMOUNT, amount).apply()
    }

    private fun SharedPreferences.Editor.resume(mode: DemoMode, style: DemoStyle): SharedPreferences.Editor =
        putString(RESUME_MODE, mode.name).putString(RESUME_STYLE, style.name)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("demo_portfolio", Context.MODE_PRIVATE)
    private fun originalKey(mode: DemoMode, style: DemoStyle) = "${mode.name}_${style.name}"

    private fun countryKey(mode: DemoMode) = "${originalKey(mode, DemoStyle.STOCKS)}_country_etfs"

    private fun DemoRun.hasRetiredFund() = holdings.any { it.symbol == RETIRED_INDONESIA_FUND }

    /** Key used before the 70-point stock rule. Those runs are kept as "previous demos". */
    /** ETF runs made before the non-US group change are kept as "previous demos". */
    fun loadPreviousEtfRuns(ctx: Context, mode: DemoMode): List<DemoRun> = listOfNotNull(
        load(ctx, originalKey(mode, DemoStyle.ETF)),
        load(ctx, originalKey(mode, DemoStyle.ETF) + "_nonus"),
        load(ctx, originalKey(mode, DemoStyle.ETF) + "_nonus" + hybridSuffix(mode)),
        load(ctx, originalKey(mode, DemoStyle.ETF) + "_nonus" + hybridSuffix(mode) + "_s60")
    ).sortedByDescending { it.started }

    private fun legacyStockKey(ctx: Context, mode: DemoMode): String {
        val country = countryKey(mode)
        val previous = load(ctx, country)
        return if (previous?.hasRetiredFund() == true) "${country}_malaysia" else country
    }

    /** Hybrid weights changed (non-US 15%, bonds 18%, gold 7%), so older Hybrid runs become previous demos. */
    private fun hybridSuffix(mode: DemoMode) = if (mode == DemoMode.HYBRID) "_h2" else ""

    private fun key(ctx: Context, mode: DemoMode, style: DemoStyle): String {
        if (style == DemoStyle.DIV_ETF || style == DemoStyle.DIV_STOCKS || style == DemoStyle.CUSTOM) return originalKey(mode, style) + "_v1"
        if (style == DemoStyle.ETF) return originalKey(mode, style) + "_nonus" + hybridSuffix(mode) + "_s60g"
        return legacyStockKey(ctx, mode) + "_nonus20" + hybridSuffix(mode) + "_f50c"
    }

    fun load(ctx: Context, mode: DemoMode, style: DemoStyle): DemoRun? = load(ctx, key(ctx, mode, style))

    fun loadPreviousStockRuns(ctx: Context, mode: DemoMode): List<DemoRun> = listOfNotNull(
        load(ctx, countryKey(mode))?.takeIf { it.hasRetiredFund() },
        load(ctx, originalKey(mode, DemoStyle.STOCKS)),
        load(ctx, legacyStockKey(ctx, mode)),
        load(ctx, legacyStockKey(ctx, mode) + "_score70"),
        if (mode == DemoMode.HYBRID) load(ctx, legacyStockKey(ctx, mode) + "_nonus20") else null,
        load(ctx, legacyStockKey(ctx, mode) + "_nonus20" + hybridSuffix(mode)),
        load(ctx, legacyStockKey(ctx, mode) + "_nonus20" + hybridSuffix(mode) + "_f50")
    ).sortedByDescending { it.started }.distinctBy { it.started }

    private fun load(ctx: Context, key: String): DemoRun? = runCatching {
        val raw = prefs(ctx).getString(key, null) ?: return null
        decode(JSONObject(raw))
    }.getOrNull()

    private fun decode(data: JSONObject): DemoRun {
        val rows = data.getJSONArray("holdings")
        val marks = data.getJSONObject("base")
        val holdings = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            DemoHolding(row.getString("symbol"), row.getString("name"), DemoGroup.valueOf(row.getString("group")),
                row.getDouble("weight"), row.optString("sector"), row.optDouble("score").takeIf { it.isFinite() })
        }
        val base = marks.keys().asSequence().associateWith { symbol ->
            val mark = marks.getJSONObject(symbol)
            DemoMark(LocalDate.parse(mark.getString("date")), mark.getDouble("price"), mark.getDouble("fx"))
        }
        val capital = data.optDouble("capital_thb").takeIf { it.isFinite() && it > 0 }
        return DemoRun(data.getLong("started"), holdings, base, capital)
    }

    private fun encode(run: DemoRun): JSONObject {
        val rows = JSONArray()
        run.holdings.forEach { holding ->
            rows.put(JSONObject().put("symbol", holding.symbol).put("name", holding.name)
                .put("group", holding.group.name).put("weight", holding.weight)
                .put("sector", holding.sector).put("score", holding.score ?: JSONObject.NULL))
        }
        val marks = JSONObject()
        run.base.forEach { (symbol, mark) ->
            marks.put(symbol, JSONObject().put("date", mark.date.toString()).put("price", mark.price).put("fx", mark.fx))
        }
        val data = JSONObject().put("started", run.started).put("holdings", rows).put("base", marks)
        run.capitalThb?.let { data.put("capital_thb", it) }
        return data
    }

    @Synchronized
    fun start(ctx: Context, mode: DemoMode, style: DemoStyle, run: DemoRun): Boolean {
        val key = key(ctx, mode, style)
        if (load(ctx, key) != null) return false
        return prefs(ctx).edit().putString(key, encode(run).toString()).resume(mode, style).commit()
    }

    /** A finished round: what it was and the result on the day it was ended (null when prices were missing). */
    data class Finished(val run: DemoRun, val ended: Long, val result: Double?)

    private fun historyKey(ctx: Context, mode: DemoMode, style: DemoStyle) = key(ctx, mode, style) + "_history"

    fun history(ctx: Context, mode: DemoMode, style: DemoStyle): List<Finished> = runCatching {
        val list = JSONArray(prefs(ctx).getString(historyKey(ctx, mode, style), null) ?: return emptyList())
        (0 until list.length()).map { list.getJSONObject(it) }.map { item ->
            Finished(decode(item), item.getLong("ended"), item.optDouble("result").takeIf { it.isFinite() })
        }.sortedByDescending { it.ended }
    }.getOrDefault(emptyList())

    /** Ends the round on screen, keeps its result, and starts [next] in the same step so nothing is lost halfway. */
    @Synchronized
    fun restart(ctx: Context, mode: DemoMode, style: DemoStyle, started: Long, result: Double?, next: DemoRun): Boolean {
        val key = key(ctx, mode, style)
        val old = load(ctx, key)?.takeIf { it.started == started } ?: return false
        val place = historyKey(ctx, mode, style)
        val list = runCatching { JSONArray(prefs(ctx).getString(place, null) ?: "[]") }.getOrDefault(JSONArray())
        list.put(encode(old).put("ended", next.started).put("result", result?.takeIf { it.isFinite() } ?: JSONObject.NULL))
        return prefs(ctx).edit().putString(place, list.toString()).putString(key, encode(next).toString()).resume(mode, style).commit()
    }

    /** Deletes only the round on screen; other modes, styles and finished rounds stay. */
    @Synchronized
    fun delete(ctx: Context, mode: DemoMode, style: DemoStyle, started: Long): Boolean {
        val key = key(ctx, mode, style)
        if (load(ctx, key)?.started != started) return false
        return prefs(ctx).edit().remove(key).commit()
    }

    @Synchronized
    fun saveCapital(ctx: Context, mode: DemoMode, style: DemoStyle, started: Long, capital: Double): Boolean {
        if (!capital.isFinite() || capital <= 0) return false
        val key = key(ctx, mode, style)
        val storage = prefs(ctx)
        val raw = storage.getString(key, null) ?: return false
        val data = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        if (data.optLong("started") != started || data.has("capital_thb")) return false
        data.put("capital_thb", capital)
        return storage.edit().putString(key, data.toString()).commit()
    }
}
