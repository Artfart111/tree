package app.portfoliotree

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Holding(
    val symbol: String,
    val name: String,
    val units: Double,
    val sprouts: Int,
    val addedDate: String,
    val existing: Boolean,
    val unitsBase: Double,
    val baseDate: String,
    val tree: Int = 0
)

data class Quote(val price: Double, val prevClose: Double, val tradingDay: String, val fetchedAt: Long)
data class DivEvent(val exDate: String, val payDate: String, val amount: Double, val est: Boolean = false)
data class DivCache(val events: List<DivEvent>, val fetchedAt: Long)
data class HistoryItem(val date: String, val symbol: String, val amount: Double, val mode: String)
data class SearchHit(val symbol: String, val name: String, val type: String)

data class AppState(
    val goal: Double = 0.0,
    val apiKey: String = "",
    val cash: Double = 0.0,
    val holdings: List<Holding> = emptyList(),
    val quotes: Map<String, Quote> = emptyMap(),
    val divs: Map<String, DivCache> = emptyMap(),
    val harvested: Set<String> = emptySet(),
    val history: List<HistoryItem> = emptyList(),
    val peak: Double = 0.0,
    val ripeNotified: Int = 0,
    val currency: String = "USD",
    val fx: Double = 0.0,
    val fxFetchedAt: Long = 0L,
    val fxManual: Boolean = false,
    val goalCur: String = "USD"
)

/** Display currency settings shared with formatting helpers. Amounts are always stored in USD. */
object Fmt {
    @Volatile var cur: String = "USD"
    @Volatile var fx: Double = 0.0
    fun set(s: AppState) { cur = s.currency; fx = s.fx }
}

fun AppState.toJson(): JSONObject {
    val o = JSONObject()
    o.put("goal", goal)
    o.put("apiKey", apiKey)
    o.put("cash", cash)
    o.put("peak", peak)
    o.put("ripeNotified", ripeNotified)
    o.put("currency", currency)
    o.put("fx", fx)
    o.put("fxFetchedAt", fxFetchedAt)
    o.put("fxManual", fxManual)
    o.put("goalCur", goalCur)

    val hs = JSONArray()
    holdings.forEach { h ->
        val j = JSONObject()
        j.put("symbol", h.symbol)
        j.put("name", h.name)
        j.put("units", h.units)
        j.put("sprouts", h.sprouts)
        j.put("addedDate", h.addedDate)
        j.put("existing", h.existing)
        j.put("unitsBase", h.unitsBase)
        j.put("baseDate", h.baseDate)
        j.put("tree", h.tree)
        hs.put(j)
    }
    o.put("holdings", hs)

    val qs = JSONObject()
    quotes.forEach { (k, q) ->
        val j = JSONObject()
        j.put("price", q.price)
        j.put("prevClose", q.prevClose)
        j.put("tradingDay", q.tradingDay)
        j.put("fetchedAt", q.fetchedAt)
        qs.put(k, j)
    }
    o.put("quotes", qs)

    val ds = JSONObject()
    divs.forEach { (k, d) ->
        val j = JSONObject()
        j.put("fetchedAt", d.fetchedAt)
        val arr = JSONArray()
        d.events.forEach { e ->
            val ej = JSONObject()
            ej.put("ex", e.exDate)
            ej.put("pay", e.payDate)
            ej.put("amt", e.amount)
            ej.put("est", e.est)
            arr.put(ej)
        }
        j.put("events", arr)
        ds.put(k, j)
    }
    o.put("divs", ds)

    val hv = JSONArray()
    harvested.forEach { hv.put(it) }
    o.put("harvested", hv)

    val hi = JSONArray()
    history.forEach { x ->
        val j = JSONObject()
        j.put("date", x.date)
        j.put("symbol", x.symbol)
        j.put("amount", x.amount)
        j.put("mode", x.mode)
        hi.put(j)
    }
    o.put("history", hi)
    return o
}

fun appStateFromJson(o: JSONObject): AppState {
    val hs = ArrayList<Holding>()
    o.optJSONArray("holdings")?.let { a ->
        for (i in 0 until a.length()) {
            val j = a.getJSONObject(i)
            hs.add(
                Holding(
                    symbol = j.getString("symbol"),
                    name = j.optString("name"),
                    units = j.optDouble("units", 0.0),
                    sprouts = j.optInt("sprouts", 0),
                    addedDate = j.optString("addedDate", ""),
                    existing = j.optBoolean("existing", true),
                    unitsBase = j.optDouble("unitsBase", 0.0),
                    baseDate = j.optString("baseDate", ""),
                    tree = j.optInt("tree", 0)
                )
            )
        }
    }
    val qs = HashMap<String, Quote>()
    o.optJSONObject("quotes")?.let { q ->
        val it = q.keys()
        while (it.hasNext()) {
            val k = it.next()
            val j = q.getJSONObject(k)
            qs[k] = Quote(j.optDouble("price", 0.0), j.optDouble("prevClose", 0.0), j.optString("tradingDay"), j.optLong("fetchedAt", 0L))
        }
    }
    val dv = HashMap<String, DivCache>()
    o.optJSONObject("divs")?.let { d ->
        val it = d.keys()
        while (it.hasNext()) {
            val k = it.next()
            val j = d.getJSONObject(k)
            val evs = ArrayList<DivEvent>()
            j.optJSONArray("events")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    evs.add(DivEvent(e.optString("ex"), e.optString("pay"), e.optDouble("amt", 0.0), e.optBoolean("est", false)))
                }
            }
            dv[k] = DivCache(evs, j.optLong("fetchedAt", 0L))
        }
    }
    val hv = HashSet<String>()
    o.optJSONArray("harvested")?.let { a -> for (i in 0 until a.length()) hv.add(a.getString(i)) }
    val hi = ArrayList<HistoryItem>()
    o.optJSONArray("history")?.let { a ->
        for (i in 0 until a.length()) {
            val j = a.getJSONObject(i)
            hi.add(HistoryItem(j.optString("date"), j.optString("symbol"), j.optDouble("amount", 0.0), j.optString("mode")))
        }
    }
    return AppState(
        goal = o.optDouble("goal", 0.0),
        apiKey = o.optString("apiKey", ""),
        cash = o.optDouble("cash", 0.0),
        holdings = hs,
        quotes = qs,
        divs = dv,
        harvested = hv,
        history = hi,
        peak = o.optDouble("peak", 0.0),
        ripeNotified = o.optInt("ripeNotified", 0),
        currency = o.optString("currency", "USD"),
        fx = o.optDouble("fx", 0.0),
        fxFetchedAt = o.optLong("fxFetchedAt", 0L),
        fxManual = o.optBoolean("fxManual", false),
        goalCur = o.optString("goalCur", "USD")
    )
}

/** Single place where state is saved. update() is synchronized so the UI and the background worker never overwrite each other. */
object Store {
    private const val PREFS = "ptree"
    private const val KEY = "state"

    fun load(c: Context): AppState {
        val s = try {
            val raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            if (raw == null) AppState() else appStateFromJson(JSONObject(raw))
        } catch (e: Exception) {
            AppState()
        }
        Fmt.set(s)
        return s
    }

    @Synchronized
    fun update(c: Context, f: (AppState) -> AppState): AppState {
        val next = Logic.normalize(f(load(c)))
        Fmt.set(next)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, next.toJson().toString()).apply()
        return next
    }
}
