package app.portfoliotree

import androidx.compose.ui.graphics.Color
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Mood(
    val emoji: String,
    val label: String,
    val top: Color,
    val bottom: Color,
    val swayDeg: Float,
    val swayMs: Int
)

val MOODS = listOf(
    Mood("☀️", "สดใสมาก", Color(0xFF3FB0FF), Color(0xFFCDEEFF), 1f, 8000),
    Mood("🌤️", "แจ่มใส", Color(0xFF78C4F2), Color(0xFFE0F3FB), 1f, 8000),
    Mood("⛅", "ฟ้าโปร่ง", Color(0xFF9CCBE6), Color(0xFFE8F2F4), 1.2f, 7000),
    Mood("☁️", "ครึ้ม", Color(0xFF8D9BA6), Color(0xFFC6CFD5), 1.6f, 6000),
    Mood("🌧️", "ฝนตก", Color(0xFF74808A), Color(0xFFA5B0B7), 2.6f, 4000),
    Mood("🌬️", "ลมแรง", Color(0xFF566370), Color(0xFF87929C), 5f, 2200),
    Mood("⛈️", "พายุ", Color(0xFF2B3340), Color(0xFF515C6C), 8f, 1300)
)

data class Fruit(
    val id: String,
    val symbol: String,
    val payDate: String,
    val perUnit: Double,
    val daysLeft: Long,
    val ripe: Boolean,
    val est: Boolean = false
)

object Logic {
    fun today(): String = LocalDate.now().toString()

    fun treeHoldings(s: AppState, idx: Int): List<Holding> = s.holdings.filter { it.tree == idx }
    fun treeCount(s: AppState): Int = (s.holdings.maxOfOrNull { it.tree } ?: 0) + 1

    fun isThai(sym: String): Boolean = sym.endsWith(".BK", ignoreCase = true)

    /** Converts a price/amount quoted in the asset's own currency (THB for SET stocks, USD otherwise) to USD. */
    fun toUsd(s: AppState, sym: String, native: Double): Double =
        if (isThai(sym)) (if (s.fx > 0) native / s.fx else 0.0) else native

    fun price(s: AppState, h: Holding): Double = toUsd(s, h.symbol, s.quotes[h.symbol]?.price ?: 0.0)
    fun value(s: AppState, h: Holding): Double = h.units * price(s, h)
    fun total(s: AppState): Double = s.holdings.sumOf { value(s, it) }

    /** Rolls the "start of day" unit counts forward and keeps the all-time peak. */
    fun normalize(s: AppState): AppState {
        val t = today()
        var hs = s.holdings.map { if (it.baseDate != t) it.copy(unitsBase = it.units, baseDate = t) else it }
        val ids = hs.map { it.tree }.distinct().sorted()
        if (ids != (0 until ids.size).toList()) hs = hs.map { it.copy(tree = ids.indexOf(it.tree)) }
        val n = s.copy(holdings = hs)
        return n.copy(peak = maxOf(n.peak, total(n)))
    }

    /** Returns (change in dollars, change in percent) of the last trading session, ignoring units bought today. */
    fun dayChange(s: AppState): Pair<Double, Double> {
        var base = 0.0
        var chg = 0.0
        for (h in s.holdings) {
            val q = s.quotes[h.symbol] ?: continue
            base += h.unitsBase * toUsd(s, h.symbol, q.prevClose)
            chg += h.unitsBase * toUsd(s, h.symbol, q.price - q.prevClose)
        }
        return Pair(chg, if (base > 0) chg / base * 100.0 else 0.0)
    }

    fun mood(p: Double): Int = when {
        p >= 2.0 -> 0
        p >= 0.5 -> 1
        p > -0.5 -> 2
        p > -1.5 -> 3
        p > -3.0 -> 4
        p > -5.0 -> 5
        else -> 6
    }

    /** The goal in USD (a goal set in baht is converted at the current rate). */
    fun goalUsd(s: AppState): Double = if (s.goalCur == "THB" && s.fx > 0) s.goal / s.fx else s.goal

    fun progress(s: AppState): Double = if (s.goal > 0) minOf(1.0, total(s) / goalUsd(s)) else 0.4
    fun treeScale(s: AppState): Float = (0.45 + 0.75 * Math.pow(progress(s), 0.7)).toFloat()
    fun reachedGoal(s: AppState): Boolean = s.goal > 0 && total(s) >= goalUsd(s)
    fun drawdown(s: AppState): Double = if (s.peak > 0) maxOf(0.0, (s.peak - total(s)) / s.peak) else 0.0

    /** Dividend fruits for one holding: payment announced, within 45 days (or already ripe), not yet harvested. */
    fun fruits(s: AppState, h: Holding): List<Fruit> {
        val ev = s.divs[h.symbol]?.events ?: return emptyList()
        val td = LocalDate.now()
        val out = ArrayList<Fruit>()
        for (e in ev) {
            val pay = try { LocalDate.parse(e.payDate) } catch (x: Exception) { continue }
            // Existing holders get events that pay on/after the day they added the asset.
            // New buyers only get events whose ex-dividend date is on/after the day they bought.
            val eligible = if (h.existing) e.payDate >= h.addedDate else e.exDate >= h.addedDate
            val id = h.symbol + "|" + e.payDate
            if (!eligible || id in s.harvested) continue
            val dl = ChronoUnit.DAYS.between(td, pay)
            if (dl > 45) continue
            val per = toUsd(s, h.symbol, e.amount)
            if (per <= 0.0) continue
            out.add(Fruit(id, h.symbol, e.payDate, per, dl, dl <= 0, e.est))
        }
        return out.sortedBy { it.payDate }.take(5)
    }

    fun ripeCount(s: AppState): Int = s.holdings.sumOf { h -> fruits(s, h).count { it.ripe } }

    fun fruitById(s: AppState, id: String): Pair<Holding, Fruit>? {
        for (h in s.holdings) {
            val f = fruits(s, h).find { it.id == id }
            if (f != null) return Pair(h, f)
        }
        return null
    }

    fun fruitProgress(f: Fruit): Float = if (f.ripe) 1f else (1f - f.daysLeft / 45f).coerceIn(0.05f, 0.99f)
}
