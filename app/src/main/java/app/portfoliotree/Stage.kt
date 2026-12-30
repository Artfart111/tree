package app.portfoliotree

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Double)

/** Where a price is in its cycle: 1 base, 2 rising, 3 topping, 4 falling. */
class StageInfo(
    /** Stage of every weekly candle, always in the order 1, 2, 3, 4; 0 where the history is too short. */
    val weeks: IntArray,
    /** Stage now, and for how many weeks. */
    val now: Int, val since: Int,
    /** A change that has started: the stage it leads to and how many of the [Stages.CONFIRM] weeks have passed. */
    val next: Int, val passed: Int,
    /** Usual weekly swing (part of the price), RSI now and the range it stays in 8 weeks out of 10. */
    val swing: Double, val rsi: Double, val rsiLow: Double, val rsiHigh: Double,
    /** Buying against selling volume over 26 weeks, -1..1; null without volume. */
    val flow: Double?,
    /** The last big rise within 5 years: from the lowest price before the highest one. */
    val low: Double, val high: Double,
    val last: Double
)

/**
 * Stages from three things measured on weekly candles, each against the asset's own habits:
 * EMA40 weeks (= 200 days) and EMA200 weeks scaled by its usual swing, and RSI against its own 5 years.
 * Shown only, never part of the score. Selling at stage 4 did worse than holding in the back test.
 */
object Stages {
    const val CONFIRM = 6
    private const val LEVEL = 0.2
    /** A rise or fall must cover this many usual weekly swings to count as a stage of its own in the history. */
    private const val SIZE = 6.0
    private const val MIN_WEEKS = 200

    private fun ema(c: DoubleArray, p: Int): DoubleArray {
        val o = DoubleArray(c.size) { Double.NaN }
        if (c.size < p) return o
        var e = 0.0
        for (i in 0 until p) e += c[i]
        e /= p
        o[p - 1] = e
        val k = 2.0 / (p + 1)
        for (i in p until c.size) { e = c[i] * k + e * (1 - k); o[i] = e }
        return o
    }

    private fun rsi(c: DoubleArray): DoubleArray {
        val o = DoubleArray(c.size) { 50.0 }
        var up = 0.0
        var down = 0.0
        for (i in 1 until c.size) {
            val x = c[i] - c[i - 1]
            val a = 1.0 / min(i, 14)
            up = up * (1 - a) + max(x, 0.0) * a
            down = down * (1 - a) + max(-x, 0.0) * a
            o[i] = if (up + down > 0) 100 * up / (up + down) else 50.0
        }
        return o
    }

    private fun clip(x: Double) = x.coerceIn(-1.0, 1.0)

    /** Usual weekly swing: average true range over the last 3 years. */
    private fun swings(w: List<Candle>, low: DoubleArray): DoubleArray {
        val tr = DoubleArray(w.size) { i ->
            val before = if (i == 0) w[0].c else w[i - 1].c
            val high = max(w[i].h, w[i].c)
            (max(high - low[i], max(abs(high - before), abs(low[i] - before))) / before).coerceIn(0.0, 1.0)
        }
        var sum = 0.0
        return DoubleArray(w.size) { i ->
            sum += tr[i]
            if (i >= 156) sum -= tr[i - 156]
            sum / min(i + 1, 156)
        }
    }

    fun of(w: List<Candle>): StageInfo? {
        val n = w.size
        if (n < MIN_WEEKS) return null
        val c = DoubleArray(n) { w[it].c }
        val low = DoubleArray(n) { if (w[it].l > 0) w[it].l else w[it].c }
        val high = DoubleArray(n) { max(w[it].h, w[it].c) }
        val swing = swings(w, low)
        val short = ema(c, 40)
        val long = ema(c, 200)
        val r = rsi(c)
        val score = DoubleArray(n)
        for (i in 30 until n) {
            var trend = 0.0
            if (i >= 53) {
                val m = max(swing[i], 0.004) / 0.055 // 5.5% a week is the middle stock
                val far = if (long[i].isNaN()) 0.0 else c[i] / long[i] - 1
                trend = (20 * clip((c[i] / short[i] - 1) / 0.15 / m) + 20 * clip((short[i] / short[i - 13] - 1) / 0.08 / m) + 10 * clip(far / 0.25 / m)) / 50
            }
            var own = 0.0
            val from = max(30, i - 260)
            if (i - from >= 100) {
                var sum = 0.0
                for (j in from until i) sum += r[j]
                val mean = sum / (i - from)
                var sq = 0.0
                for (j in from until i) sq += (r[j] - mean) * (r[j] - mean)
                val sd = sqrt(sq / (i - from))
                if (i >= 53 && sd > 0) own = clip((r[i] - mean) / sd / 1.5)
            }
            score[i] = (50 * trend + 15 * own) / 65
        }

        // Live label: a new stage must hold CONFIRM weeks.
        val live = IntArray(n)
        var cur = 0
        var cand = 0
        var k = 0
        for (i in 60 until n) {
            val want = if (score[i] > LEVEL) 2 else if (score[i] < -LEVEL) 4 else if (cur == 4 || cur == 1) 1 else 3
            if (want == cur) { cand = 0; k = 0 } else {
                if (want == cand) k++ else { cand = want; k = 1 }
                if (k >= CONFIRM || cur == 0) { cur = want; cand = 0; k = 0 }
            }
            live[i] = cur
        }
        val weeks = inOrder(live, high, low, swing)
        var since = 1
        while (since < n && weeks[n - 1 - since] == weeks[n - 1]) since++

        val recent = r.copyOfRange(max(0, n - 260), n).also { it.sort() }
        fun at(q: Double): Double {
            val p = q * (recent.size - 1)
            val a = p.toInt()
            return recent[a] + (recent[min(a + 1, recent.size - 1)] - recent[a]) * (p - a)
        }
        var all = 0.0
        var net = 0.0
        for (i in n - 26 until n) { all += w[i].v; net += w[i].v * (if (c[i] > c[i - 1]) 1 else if (c[i] < c[i - 1]) -1 else 0) }
        val first = max(0, n - 260)
        val top = (first until n).maxByOrNull { high[it] } ?: first
        val bottom = (first..top).minByOrNull { low[it] } ?: first
        return StageInfo(
            weeks, weeks[n - 1], since, cand, k, swing[n - 1], r[n - 1], at(0.1), at(0.9),
            if (all > 0) net / all else null, low[bottom], high[top], c[n - 1]
        )
    }

    /** Rewrites the past in the order 1, 2, 3, 4: small moves join the trend around them, tops start at the peak and bases at the low. */
    private fun inOrder(live: IntArray, high: DoubleArray, low: DoubleArray, swing: DoubleArray): IntArray {
        class Trend(val up: Boolean, val start: Int, var end: Int)
        val n = live.size
        val first = live.indexOfFirst { it > 0 }
        val ts = ArrayList<Trend>()
        for (i in first until n) {
            val last = ts.lastOrNull()
            if (last == null) ts.add(Trend(live[i] == 2 || live[i] == 3, i, i))
            else if ((live[i] == 2 && !last.up) || (live[i] == 4 && last.up)) ts.add(Trend(live[i] == 2, i, i))
            else last.end = i
        }
        /** Highest or lowest week between trend k-1 and trend k. */
        fun turn(k: Int): Int {
            var best = ts[k - 1].start
            for (i in ts[k - 1].start..ts[k].start) if (if (ts[k].up) low[i] < low[best] else high[i] > high[best]) best = i
            return best
        }
        while (ts.size > 2) {
            var small = SIZE
            var at = -1
            for (k in 1 until ts.size - 1) {
                val a = turn(k)
                val b = turn(k + 1)
                val size = (if (ts[k].up) ln(high[b] / low[a]) else ln(high[a] / low[b])) / max(swing[a], 0.004)
                if (size < small) { small = size; at = k }
            }
            if (at < 0) break
            ts[at - 1].end = ts[at + 1].end
            ts.removeAt(at)
            ts.removeAt(at)
        }
        val y = IntArray(n)
        for (i in first until n) y[i] = if (ts[0].up) 2 else 4
        for (k in 1 until ts.size) {
            val a = turn(k)
            val start = max(ts[k].start, a + 2)
            for (i in a + 1 until n) y[i] = if (ts[k].up) (if (i < start) 1 else 2) else (if (i < start) 3 else 4)
        }
        val end = live[n - 1]
        val last = ts.last()
        if (end == (if (last.up) 3 else 1)) {
            var a = last.start
            for (i in last.start until n) if (if (last.up) high[i] > high[a] else low[i] < low[a]) a = i
            for (i in min(a + 1, n - 1) until n) y[i] = end
        }
        return y
    }
}
