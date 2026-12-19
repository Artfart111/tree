package app.portfoliotree

import java.time.LocalDate
import kotlin.math.abs

internal enum class DemoGroup(val label: String) {
    GROWTH("หุ้น Growth"), CORE("หุ้นนอก US"), DEFENSIVE("หุ้น Defensive"),
    BONDS("พันธบัตร"), CASH("เงินสด USD"), GOLD("ทองคำ"), BITCOIN("บิตคอยน์"),
    CYCLICAL("หุ้นสหรัฐฯ อื่น ๆ"), DIVIDEND("ปันผล & Income"),
    CUSTOM_ETF("ETF ที่เลือกเอง"), CUSTOM_STOCK("หุ้นที่เลือกเอง")
}

internal enum class DemoMode(val label: String, val weights: List<Int>, val maxStock: Double) {
    AGGRESSIVE("Aggressive", listOf(40, 20, 10, 10, 3, 4, 3, 10), 0.10),
    HYBRID("Hybrid", listOf(25, 15, 20, 18, 3, 7, 2, 10), 0.075),
    DEFENSIVE("Defensive", listOf(8, 15, 25, 25, 12, 8, 2, 5), 0.05)
}

internal enum class DemoStyle(val label: String) {
    CUSTOM("Custom"), ETF("ETF"), STOCKS("หุ้นท็อป 3"), DIV_ETF("Dividend ETF"), DIV_STOCKS("หุ้น Dividend Top 10")
}

internal const val DEMO_CASH = "USD"
/** A stock is held only when its score is at least this; the sector weight is split among those that qualify (up to 3). */
internal const val DEMO_MIN_STOCK_SCORE = 70.0
/** A stock must also have a fundamentals score of at least this (stocks with no fundamentals data are excluded). */
internal const val DEMO_MIN_FUND_SCORE = 50.0

internal fun demoStockPasses(stock: StockRow, score: Double): Boolean =
    score >= DEMO_MIN_STOCK_SCORE && (stock.fund ?: -1.0) >= DEMO_MIN_FUND_SCORE

/** Weight multiplier by fundamentals score: 50-59 -> 1, 60-69 -> 1.5, 70+ -> 2. */
internal fun demoFundMultiplier(fund: Double?): Double = when {
    fund == null -> 1.0
    fund >= 70.0 -> 2.0
    fund >= 60.0 -> 1.5
    else -> 1.0
}
internal val demoRegions = listOf("VOO", "VGK", "EWJ", "VWO")
private val demoEquityGroups = mapOf(
    DemoGroup.GROWTH to listOf("XLK", "XLC", "XLY"),
    DemoGroup.CORE to listOf("VEA", "VWO"),
    DemoGroup.DEFENSIVE to listOf("XLP", "XLV", "XLU"),
    DemoGroup.CYCLICAL to listOf("XLE", "XLF", "XLI", "XLB", "XLRE")
)

internal data class DemoHolding(
    val symbol: String, val name: String, val group: DemoGroup, val weight: Double,
    val sector: String = "", val score: Double? = null
)

internal data class DemoPortfolio(val holdings: List<DemoHolding>, val unfilled: List<String>, val belowScore: List<String> = emptyList())

/** ETF style: score-driven. Only ETFs scoring at least this are held; weight grows with the score above it. */
internal const val DEMO_MIN_ETF_SCORE = 60.0

private class EtfCaps(val equity: Double, val sector: Double, val nonUs: Double, val gold: Double, val btc: Double, val bonds: Double)

private fun DemoMode.etfCaps() = when (this) {
    DemoMode.AGGRESSIVE -> EtfCaps(0.80, 0.20, 0.20, 0.07, 0.05, 0.12)
    DemoMode.HYBRID -> EtfCaps(0.65, 0.15, 0.15, 0.09, 0.03, 0.20)
    DemoMode.DEFENSIVE -> EtfCaps(0.45, 0.10, 0.15, 0.12, 0.02, 0.30)
}

private val demoUsSectorGroup = mapOf(
    "XLK" to DemoGroup.GROWTH, "XLC" to DemoGroup.GROWTH, "XLY" to DemoGroup.GROWTH,
    "XLP" to DemoGroup.DEFENSIVE, "XLV" to DemoGroup.DEFENSIVE, "XLU" to DemoGroup.DEFENSIVE
)

private fun demoEtfPortfolio(mode: DemoMode, scan: FundScan?, weekly: Boolean): DemoPortfolio {
    val rows = scan?.rows.orEmpty().associateBy { it.sym }
    val catalog = FUND_ALL.associateBy { it.sym }
    val caps = mode.etfCaps()
    val holdings = mutableListOf<DemoHolding>()
    val unfilled = mutableListOf<String>()
    val below = mutableListOf<String>()
    fun score(sym: String) = rows[sym]?.scoreFor(weekly)?.takeIf { it.isFinite() }

    // Equity ETFs: 11 US sectors plus VEA/VWO (non-US capped together, split 70/30).
    val cap = mutableMapOf<String, Double>()
    val raw = mutableMapOf<String, Double>()
    for (sym in FUND_SECTORS.map { it.sym } + listOf("VEA", "VWO")) {
        val sc = score(sym)
        if (sc == null) { unfilled += catalog.getValue(sym).sector; continue }
        if (sc < DEMO_MIN_ETF_SCORE) { below += catalog.getValue(sym).sector; continue }
        raw[sym] = sc - DEMO_MIN_ETF_SCORE + 1.0
        cap[sym] = when (sym) { "VEA" -> caps.nonUs * 0.7; "VWO" -> caps.nonUs * 0.3; else -> caps.sector }
    }
    val alloc = mutableMapOf<String, Double>()
    var budget = caps.equity
    var open = raw.keys.toMutableSet()
    while (budget > 1e-9 && open.isNotEmpty()) {
        val sum = open.sumOf { raw.getValue(it) }
        val capped = open.filter { raw.getValue(it) / sum * budget >= cap.getValue(it) - alloc.getOrDefault(it, 0.0) - 1e-12 }
        if (capped.isEmpty()) {
            open.forEach { alloc[it] = alloc.getOrDefault(it, 0.0) + raw.getValue(it) / sum * budget }
            budget = 0.0
        } else {
            for (sym in capped) {
                val room = cap.getValue(sym) - alloc.getOrDefault(sym, 0.0)
                alloc[sym] = alloc.getOrDefault(sym, 0.0) + room
                budget -= room
            }
            open = open.filterNot { it in capped }.toMutableSet()
        }
    }
    for ((sym, w) in alloc.entries.sortedByDescending { it.value }) {
        if (w <= 0.0) continue
        val group = when (sym) { "VEA", "VWO" -> DemoGroup.CORE; else -> demoUsSectorGroup[sym] ?: DemoGroup.CYCLICAL }
        holdings += DemoHolding(sym, catalog.getValue(sym).sector, group, w, score = score(sym))
    }
    // Gold and Bitcoin: held only when they pass; weight grows with the score, up to their caps.
    fun satellite(sym: String, name: String, group: DemoGroup, max: Double, floor: Double = 0.0) {
        val sc = score(sym)
        if (sc == null || sc < DEMO_MIN_ETF_SCORE) {
            // Below the score line: hold only the guaranteed minimum (gold), if there is one.
            if (sc != null && floor > 0.0) holdings += DemoHolding(sym, name, group, floor, score = sc) else if (sc != null) below += name
            return
        }
        val w = maxOf(floor, max * (0.5 + (sc - DEMO_MIN_ETF_SCORE) / 80.0).coerceIn(0.5, 1.0))
        holdings += DemoHolding(sym, name, group, w, score = sc)
    }
    satellite("GLD", "ทองคำ", DemoGroup.GOLD, caps.gold, 0.03)
    satellite("IBIT", "บิตคอยน์", DemoGroup.BITCOIN, caps.btc)
    // Whatever is left goes to bonds first (up to the cap), then cash.
    val left = (1.0 - holdings.sumOf { it.weight }).coerceAtLeast(0.0)
    val bondSym = listOf("BND", "TLT").maxByOrNull { score(it) ?: -1.0 } ?: "BND"
    val bonds = minOf(left, caps.bonds)
    if (bonds > 0.0) holdings += DemoHolding(bondSym, catalog.getValue(bondSym).sector, DemoGroup.BONDS, bonds, score = score(bondSym))
    if (left - bonds > 1e-9) holdings += DemoHolding(DEMO_CASH, DemoGroup.CASH.label, DemoGroup.CASH, left - bonds)
    return DemoPortfolio(holdings, unfilled, below)
}

// ---- Dividend & income styles -------------------------------------------------------------
private class DivCaps(val equity: Double, val gold: Double, val bonds: Double, val tech: Double)

private fun DemoMode.divCaps() = when (this) {
    DemoMode.AGGRESSIVE -> DivCaps(0.80, 0.07, 0.12, 0.15)
    DemoMode.HYBRID -> DivCaps(0.65, 0.09, 0.20, 0.12)
    DemoMode.DEFENSIVE -> DivCaps(0.45, 0.12, 0.30, 0.08)
}

/** Splits [budget] by [raw] weight; no item exceeds its cap in [cap]. Whatever cannot be placed is left out of the result. */
private fun demoWaterFill(raw: Map<String, Double>, cap: Map<String, Double>, budgetIn: Double): Map<String, Double> {
    val alloc = mutableMapOf<String, Double>()
    var budget = budgetIn
    var open = raw.keys.toMutableSet()
    while (budget > 1e-9 && open.isNotEmpty()) {
        val sum = open.sumOf { raw.getValue(it) }
        val capped = open.filter { raw.getValue(it) / sum * budget >= cap.getValue(it) - alloc.getOrDefault(it, 0.0) - 1e-12 }
        if (capped.isEmpty()) {
            open.forEach { alloc[it] = alloc.getOrDefault(it, 0.0) + raw.getValue(it) / sum * budget }
            budget = 0.0
        } else {
            for (sym in capped) {
                val room = cap.getValue(sym) - alloc.getOrDefault(sym, 0.0)
                alloc[sym] = alloc.getOrDefault(sym, 0.0) + room
                budget -= room
            }
            open = open.filterNot { it in capped }.toMutableSet()
        }
    }
    return alloc
}

/** Gold through IAUI (the income version), then bonds and cash for what is left. No Bitcoin in the dividend styles. */
private fun demoDivTail(
    holdings: MutableList<DemoHolding>, rows: Map<String, EtfRow>, caps: DivCaps, weekly: Boolean,
    unfilled: MutableList<String>, below: MutableList<String>, waitingCash: Double
) {
    val catalog = FUND_ALL.associateBy { it.sym }
    val sc = rows["IAUI"]?.scoreFor(weekly)?.takeIf { it.isFinite() }
    if (sc == null) unfilled += "ทองคำ (IAUI)" else {
        val w = if (sc < DEMO_MIN_ETF_SCORE) 0.03 else maxOf(0.03, caps.gold * (0.5 + (sc - DEMO_MIN_ETF_SCORE) / 80.0).coerceIn(0.5, 1.0))
        holdings += DemoHolding("IAUI", "ทองคำ + ออปชัน (IAUI)", DemoGroup.GOLD, w, score = sc)
    }
    val left = (1.0 - holdings.sumOf { it.weight } - waitingCash).coerceAtLeast(0.0)
    val bondSym = listOf("BND", "TLT").maxByOrNull { rows[it]?.scoreFor(weekly) ?: -1.0 } ?: "BND"
    val bonds = minOf(left, caps.bonds)
    if (bonds > 0.0) holdings += DemoHolding(bondSym, catalog.getValue(bondSym).sector, DemoGroup.BONDS, bonds, score = rows[bondSym]?.scoreFor(weekly))
    val cash = left - bonds + waitingCash
    if (cash > 1e-9) holdings += DemoHolding(DEMO_CASH, DemoGroup.CASH.label, DemoGroup.CASH, cash)
}

private fun demoDivEtfPortfolio(mode: DemoMode, scan: FundScan?, weekly: Boolean): DemoPortfolio {
    val rows = scan?.rows.orEmpty().associateBy { it.sym }
    val caps = mode.divCaps()
    val holdings = mutableListOf<DemoHolding>()
    val unfilled = mutableListOf<String>()
    val below = mutableListOf<String>()
    val raw = mutableMapOf<String, Double>()
    val cap = mutableMapOf<String, Double>()
    for (sym in listOf("SCHD", "VYMI", "GPIQ", "VNQ")) {
        val name = FUND_DIVIDEND.first { it.sym == sym }.sector
        val sc = rows[sym]?.scoreFor(weekly)?.takeIf { it.isFinite() }
        if (sc == null) { unfilled += name; continue }
        if (sc < DEMO_MIN_ETF_SCORE) { below += name; continue }
        raw[sym] = sc - DEMO_MIN_ETF_SCORE + 1.0
        cap[sym] = if (sym == "VNQ") 0.10 else 0.30
    }
    val alloc = demoWaterFill(raw, cap, caps.equity)
    for ((sym, w) in alloc.entries.sortedByDescending { it.value }) {
        if (w <= 0.0) continue
        val name = FUND_DIVIDEND.first { it.sym == sym }.sector
        val group = if (sym == "GPIQ") DemoGroup.GROWTH else DemoGroup.DIVIDEND
        holdings += DemoHolding(sym, name, group, w, score = rows[sym]?.scoreFor(weekly))
    }
    demoDivTail(holdings, rows, caps, weekly, unfilled, below, 0.0)
    return DemoPortfolio(holdings, unfilled, below)
}

private fun demoDivStocksPortfolio(mode: DemoMode, scan: FundScan?, weekly: Boolean): DemoPortfolio {
    val rows = scan?.rows.orEmpty().associateBy { it.sym }
    val caps = mode.divCaps()
    val holdings = mutableListOf<DemoHolding>()
    val unfilled = mutableListOf<String>()
    val below = mutableListOf<String>()
    // Tech exposure only through GPIQ (valuation from QQQ), sized like a satellite up to its cap.
    var tech = 0.0
    val gp = rows["GPIQ"]?.scoreFor(weekly)?.takeIf { it.isFinite() }
    if (gp == null) unfilled += "เทคโนโลยี (GPIQ)"
    else if (gp < DEMO_MIN_ETF_SCORE) below += "เทคโนโลยี (GPIQ)"
    else {
        tech = caps.tech * (0.5 + (gp - DEMO_MIN_ETF_SCORE) / 80.0).coerceIn(0.5, 1.0)
        holdings += DemoHolding("GPIQ", FUND_DIVIDEND.first { it.sym == "GPIQ" }.sector, DemoGroup.GROWTH, tech, score = gp)
    }
    // Non-US dividends through VYMI as one fund (its holdings are multi-currency), sized like GPIQ up to the same cap.
    var foreign = 0.0
    val vy = rows["VYMI"]?.scoreFor(weekly)?.takeIf { it.isFinite() }
    if (vy == null) unfilled += "ปันผลต่างประเทศ (VYMI)"
    else if (vy < DEMO_MIN_ETF_SCORE) below += "ปันผลต่างประเทศ (VYMI)"
    else {
        foreign = caps.tech * (0.5 + (vy - DEMO_MIN_ETF_SCORE) / 80.0).coerceIn(0.5, 1.0)
        holdings += DemoHolding("VYMI", FUND_DIVIDEND.first { it.sym == "VYMI" }.sector, DemoGroup.CORE, foreign, score = vy)
    }
    // Pool: top-10 holdings of the dividend funds, US tickers only, de-duplicated.
    val sources = listOf("SCHD", "VYM", "VIG", "HDV", "VNQ")
    val reits = rows["VNQ"]?.holdings.orEmpty().map { it.sym }.toSet()
    val pool = sources.flatMap { rows[it]?.holdings.orEmpty() }
        .filter { it.sym.isNotBlank() && !it.sym.contains('.') }.distinctBy { it.sym }
    val ref = FundScore.median(pool.filter { it.sym !in reits }.mapNotNull { it.pe })
    val refReit = FundScore.median(pool.filter { it.sym in reits }.mapNotNull { it.pe })
    val scored = pool.mapNotNull { st ->
        val sc = st.scoreFor(weekly, if (st.sym in reits) refReit ?: ref else ref)?.takeIf { it.isFinite() }
        sc?.let { st to it }
    }
    val picks = scored.filter { (st, sc) ->
        sc >= DEMO_MIN_STOCK_SCORE && (st.fund ?: -1.0) >= (if (st.sym in reits) 40.0 else DEMO_MIN_FUND_SCORE)
    }.sortedWith(compareByDescending<Pair<StockRow, Double>> { it.second }.thenBy { it.first.sym }).take(10)
    var waiting = 0.0
    if (pool.isEmpty() || scored.isEmpty()) unfilled += "หุ้นปันผล"
    else if (picks.isEmpty()) below += "หุ้นปันผล"
    val budget = (caps.equity - tech - foreign).coerceAtLeast(0.0)
    if (picks.isNotEmpty()) {
        val mult = picks.map { demoFundMultiplier(it.first.fund) }
        picks.forEachIndexed { i, (st, sc) ->
            val share = budget * mult[i] / mult.sum()
            val w = minOf(share, mode.maxStock)
            waiting += share - w
            holdings += DemoHolding(st.sym, st.name, DemoGroup.DIVIDEND, w, if (st.sym in reits) "REIT" else "", sc)
        }
    } else waiting += budget
    demoDivTail(holdings, rows, caps, weekly, unfilled, below, waiting)
    return DemoPortfolio(holdings, unfilled, below)
}

/**
 * Custom style: the user only picks funds and stocks. ETFs need a score of 60+; stocks 70+ with fundamentals 50+.
 * Weight follows the score above the bar, capped per holding; the rest goes to bonds, then cash.
 */
private fun demoCustomPortfolio(mode: DemoMode, scan: FundScan?, weekly: Boolean): DemoPortfolio {
    val rows = scan?.rows.orEmpty()
    val picks = rows.filter { it.parent == CUSTOM_PARENT }
    val caps = mode.divCaps()
    val holdings = mutableListOf<DemoHolding>()
    val unfilled = mutableListOf<String>()
    val below = mutableListOf<String>()
    if (picks.isEmpty()) {
        unfilled += "ยังไม่ได้เลือกหุ้น/ETF (เพิ่มในหน้าสแกน)"
        return DemoPortfolio(emptyList(), unfilled, below)
    }
    val raw = mutableMapOf<String, Double>()
    val cap = mutableMapOf<String, Double>()
    for (r in picks) {
        val sc = r.scoreFor(weekly)?.takeIf { it.isFinite() && r.price != null }
        val isStock = r.alt == "หุ้น"
        if (sc == null) { below += r.sym + " (ไม่มีข้อมูล)"; continue }
        val bar = if (isStock) DEMO_MIN_STOCK_SCORE else DEMO_MIN_ETF_SCORE
        val fundOk = !isStock || (r.fund ?: -1.0) >= DEMO_MIN_FUND_SCORE
        if (sc < bar || !fundOk) { below += r.sym; continue }
        raw[r.sym] = (sc - bar + 1.0) * (if (isStock) demoFundMultiplier(r.fund) else 1.0)
        cap[r.sym] = if (isStock) mode.maxStock else 0.30
    }
    val alloc = demoWaterFill(raw, cap, caps.equity)
    for ((sym, w) in alloc.entries.sortedByDescending { it.value }) {
        if (w <= 0.0) continue
        val r = picks.first { it.sym == sym }
        val stock = r.alt == "หุ้น"
        holdings += DemoHolding(sym, r.sector, if (stock) DemoGroup.CUSTOM_STOCK else DemoGroup.CUSTOM_ETF, w, score = r.scoreFor(weekly))
    }
    val byRow = rows.associateBy { it.sym }
    val left = (1.0 - holdings.sumOf { it.weight }).coerceAtLeast(0.0)
    val bondSym = listOf("BND", "TLT").maxByOrNull { byRow[it]?.scoreFor(weekly) ?: -1.0 } ?: "BND"
    val bonds = minOf(left, caps.bonds)
    if (bonds > 1e-9) holdings += DemoHolding(bondSym, FUND_ALL.first { it.sym == bondSym }.sector, DemoGroup.BONDS, bonds, score = byRow[bondSym]?.scoreFor(weekly))
    val cash = left - bonds
    if (cash > 1e-9) holdings += DemoHolding(DEMO_CASH, DemoGroup.CASH.label, DemoGroup.CASH, cash)
    return DemoPortfolio(holdings, unfilled, below)
}

internal fun demoPortfolio(mode: DemoMode, style: DemoStyle, scan: FundScan?, weekly: Boolean): DemoPortfolio {
    if (style == DemoStyle.CUSTOM) return demoCustomPortfolio(mode, scan, weekly)
    if (style == DemoStyle.DIV_ETF) return demoDivEtfPortfolio(mode, scan, weekly)
    if (style == DemoStyle.DIV_STOCKS) return demoDivStocksPortfolio(mode, scan, weekly)
    if (style == DemoStyle.ETF) return demoEtfPortfolio(mode, scan, weekly)
    val rows = scan?.rows.orEmpty().associateBy { it.sym }
    val catalog = FUND_ALL.associateBy { it.sym }
    val holdings = mutableListOf<DemoHolding>()
    val unfilled = mutableListOf<String>()
    val belowScore = mutableListOf<String>()
    var waitingCash = 0.0
    for ((group, percent) in DemoGroup.entries.zip(mode.weights)) {
        val total = percent / 100.0
        val sectors = demoEquityGroups[group]
        if (sectors != null) {
            val strength = sectors.associateWith { 1.0 + (rows[it]?.scoreFor(weekly)?.takeIf(Double::isFinite) ?: 50.0).coerceIn(0.0, 100.0) / 100.0 }
            // Non-US group: fixed 70% developed (VEA) / 30% emerging (VWO).
            val fixed = if (group == DemoGroup.CORE) mapOf("VEA" to 0.7, "VWO" to 0.3) else null
            val strengthSum = strength.values.sum()
            for (symbol in sectors) {
                val sector = catalog.getValue(symbol).sector
                val row = rows[symbol]
                val weight = total * (fixed?.get(symbol) ?: (strength.getValue(symbol) / strengthSum))
                if (style == DemoStyle.ETF) {
                    holdings += DemoHolding(symbol, sector, group, weight, score = row?.scoreFor(weekly))
                } else if (catalog.getValue(symbol).intl) {
                    val bestCountry = FUND_COUNTRIES.asSequence()
                        .filter { it.parent == symbol }
                        .mapNotNull { fund ->
                            val score = rows[fund.sym]?.scoreFor(weekly)?.takeIf(Double::isFinite)
                            score?.let { fund to it }
                        }
                        .maxByOrNull { it.second }
                    if (bestCountry != null && bestCountry.first.sym == SET50_FUND) {
                        val srow = rows[SET50_FUND]
                        val sref = FundScore.median(srow?.holdings.orEmpty().mapNotNull { it.pe })
                        val scoredSet = srow?.holdings.orEmpty().distinctBy { it.sym }
                            .mapNotNull { st -> st.scoreFor(weekly, sref)?.takeIf { it.isFinite() }?.let { st to it } }
                            .sortedByDescending { it.second }
                        val picks = scoredSet.filter { demoStockPasses(it.first, it.second) }.take(3)
                        if (picks.isNotEmpty()) {
                            val mult = picks.map { demoFundMultiplier(it.first.fund) }
                            picks.forEachIndexed { i, (st, sc) ->
                                val share = weight * mult[i] / mult.sum()
                                val w = minOf(share, mode.maxStock)
                                waitingCash += share - w
                                holdings += DemoHolding(st.sym, st.name, group, w, "ไทย SET50", sc)
                            }
                        }
                        else { waitingCash += weight; if (scoredSet.isEmpty()) unfilled += "ไทย SET50" else belowScore += "ไทย SET50" }
                    } else holdings += if (bestCountry != null) {
                        val (fund, score) = bestCountry
                        DemoHolding(fund.sym, fund.sector, group, weight, sector, score)
                    } else {
                        DemoHolding(symbol, sector, group, weight, score = row?.scoreFor(weekly))
                    }
                } else {
                    val ref = FundScore.median(row?.holdings.orEmpty().mapNotNull { it.pe })
                    val scored = row?.holdings.orEmpty().distinctBy { it.sym }
                        .mapNotNull { stock ->
                            val score = stock.scoreFor(weekly, ref) ?: return@mapNotNull null
                            if (stock.sym.isBlank() || !score.isFinite()) null else stock to score
                        }
                        .sortedWith(compareByDescending<Pair<StockRow, Double>> { it.second }.thenBy { it.first.sym })
                    val top = scored.filter { demoStockPasses(it.first, it.second) }.take(3)
                    if (top.isEmpty()) {
                        waitingCash += weight
                        // No data at all is "unfilled"; data present but nothing reaches 70 is a deliberate cash slot.
                        if (scored.isEmpty()) unfilled += sector else belowScore += sector
                    } else {
                        val mult = top.map { demoFundMultiplier(it.first.fund) }
                        top.forEachIndexed { i, (stock, score) ->
                            val share = weight * mult[i] / mult.sum()
                            val w = minOf(share, mode.maxStock)
                            waitingCash += share - w
                            holdings += DemoHolding(stock.sym, stock.name, group, w, sector, score)
                        }
                    }
                }
            }
            continue
        }
        when (group) {
            DemoGroup.BONDS -> {
                val candidates = listOf("BND", "TLT")
                val symbol = candidates.maxBy { rows[it]?.scoreFor(weekly) ?: -1.0 }
                holdings += DemoHolding(symbol, catalog.getValue(symbol).sector, group, total, score = rows[symbol]?.scoreFor(weekly))
            }
            DemoGroup.GOLD -> holdings += DemoHolding("GLD", "SPDR Gold Shares", group, total)
            DemoGroup.BITCOIN -> holdings += DemoHolding("IBIT", "iShares Bitcoin Trust", group, total)
            DemoGroup.CASH -> holdings += DemoHolding(DEMO_CASH, group.label, group, total)
            else -> Unit
        }
    }
    if (waitingCash > 0.0) holdings += DemoHolding(DEMO_CASH, "เงินสดรอหุ้นที่คะแนนถึงเกณฑ์", DemoGroup.CASH, waitingCash)
    return DemoPortfolio(holdings, unfilled, belowScore)
}

internal enum class DemoSignal(val label: String) { UP("บวก"), FLAT("กลาง"), DOWN("ลบ"), MISSING("ข้อมูลไม่ครบ") }
internal data class DemoReading(val signal: DemoSignal, val detail: String)
internal data class DemoRegime(
    val mode: DemoMode?, val candidate: DemoMode?, val date: LocalDate?, val readings: List<DemoReading>
)

internal data class DemoChart(
    val closes: Map<LocalDate, Double>,
    val quoteDay: LocalDate,
    val quote: Double,
    val currency: String,
    val splits: Map<LocalDate, Double> = emptyMap(),
    /** Cash dividend per share by ex-date (same price basis as [closes]). */
    val dividends: Map<LocalDate, Double> = emptyMap()
) {
    fun onOrBefore(day: LocalDate): Double? {
        val match = closes.keys.lastOrNull { it <= day } ?: return null
        return closes[match]?.takeIf { match >= day.minusDays(7) }
    }
}

internal fun demoModeFor(signals: List<DemoSignal>): DemoMode? {
    if (signals.size != 4 || DemoSignal.MISSING in signals) return null
    val trend = signals[0]
    val volatility = signals[2]
    return when {
        signals.count { it == DemoSignal.DOWN } >= 3 ||
            (trend == DemoSignal.DOWN && volatility == DemoSignal.DOWN) -> DemoMode.DEFENSIVE
        signals.count { it == DemoSignal.UP } >= 3 && volatility != DemoSignal.DOWN -> DemoMode.AGGRESSIVE
        else -> DemoMode.HYBRID
    }
}

internal fun demoRegime(
    charts: Map<String, DemoChart>, realYields: Map<LocalDate, Double>, cutoff: LocalDate
): DemoRegime {
    fun samples(symbol: String, day: LocalDate, count: Int): List<Double> {
        val values = charts[symbol]?.closes.orEmpty().entries.filter { it.key <= day }
        if (values.lastOrNull()?.key?.let { it >= day.minusDays(5) } != true) return emptyList()
        return values.takeLast(count).map { it.value }
    }
    fun readings(day: LocalDate): List<DemoReading> {
        fun breadth(symbols: List<String>, window: Int, upper: Int, lower: Int, label: String): DemoReading {
            val series = symbols.map { samples(it, day, window) }
            if (series.any { it.size < window }) return DemoReading(DemoSignal.MISSING, label)
            val above = series.count { it.last() > it.average() }
            val signal = if (above >= upper) DemoSignal.UP else if (above <= lower) DemoSignal.DOWN else DemoSignal.FLAT
            return DemoReading(signal, "$label · $above/${symbols.size} เหนือเส้นเฉลี่ย $window วัน")
        }

        val trend = breadth(demoRegions, 200, 3, 1, "ตลาดโลก")
        val sectors = breadth(FUND_SECTORS.map { it.sym }, 50, 7, 4, "ความกว้างของตลาดสหรัฐฯ")
        val vix = samples("^VIX", day, 61)
        val volatility = if (vix.size < 61) DemoReading(DemoSignal.MISSING, "ความผันผวน VIX") else {
            val latest = vix.last()
            val reference = vix.dropLast(1).average()
            val signal = when {
                latest >= 30.0 || (latest >= 22.0 && latest >= reference * 1.2) -> DemoSignal.DOWN
                latest <= 20.0 && latest <= reference -> DemoSignal.UP
                else -> DemoSignal.FLAT
            }
            DemoReading(signal, "VIX ${fmtDemoNumber(latest)} · เฉลี่ย 60 วัน ${fmtDemoNumber(reference)}")
        }
        val real = realYields.entries.filter { it.key <= day }.takeLast(6)
        val rate = if (real.size < 6 || real.last().key < day.minusDays(7)) {
            DemoReading(DemoSignal.MISSING, "ดอกเบี้ยแท้จริงสหรัฐฯ 10 ปี")
        } else {
            val delta = (real.last().value - real.first().value) * 100
            val signal = when {
                delta <= -5.0 + 1e-8 -> DemoSignal.UP
                delta >= 5.0 - 1e-8 -> DemoSignal.DOWN
                else -> DemoSignal.FLAT
            }
            DemoReading(signal, "ดอกเบี้ยแท้จริง 10 ปี · 5 วัน ${fmtDemoNumber(delta)} bps")
        }
        return listOf(trend, sectors, volatility, rate)
    }

    val days = charts["VOO"]?.closes.orEmpty().keys.filter { it <= cutoff }.takeLast(30)
    val day = days.lastOrNull()?.takeIf { it >= cutoff.minusDays(6) }
        ?: return DemoRegime(null, null, null, emptyList())
    var confirmed: DemoMode? = null
    var previous: DemoMode? = null
    var current = emptyList<DemoReading>()
    for (date in days) {
        current = readings(date)
        val candidate = demoModeFor(current.map { it.signal })
        if (candidate != null && candidate == previous) confirmed = candidate
        previous = candidate
    }
    return DemoRegime(confirmed.takeIf { previous != null }, previous, day, current)
}

internal data class DemoMark(val date: LocalDate, val price: Double, val fx: Double)

internal data class DemoPrices(val charts: Map<String, DemoChart>, val fx: Map<String, DemoChart>) {
    fun mark(symbol: String, reference: LocalDate, historical: Boolean): DemoMark? {
        if (symbol == DEMO_CASH) return DemoMark(reference, 1.0, 1.0)
        val chart = charts[symbol] ?: return null
        val date = if (historical) reference else chart.quoteDay.takeIf { abs(it.toEpochDay() - reference.toEpochDay()) <= 7 } ?: return null
        val price = if (historical) chart.onOrBefore(date) ?: return null else chart.quote
        if (chart.currency == "USD") return DemoMark(date, price, 1.0)
        val rateChart = fx[chart.currency] ?: return null
        val rate = if (historical || rateChart.quoteDay > date) {
            rateChart.onOrBefore(date) ?: return null
        } else if (rateChart.quoteDay >= date.minusDays(7)) rateChart.quote else return null
        return DemoMark(date, price, rate)
    }
}

/** [value] is the total return including dividends (paid out as cash, not reinvested); [dividend] is the part from dividends. */
internal data class DemoPeriod(val from: LocalDate, val to: LocalDate, val value: Double?, val dividend: Double? = null)

/** Dividends paid between ex-dates (from, to], as a fraction of the starting price, converted at the end rate. */
internal fun DemoPrices.dividendReturn(symbol: String, from: LocalDate, to: LocalDate, before: DemoMark, after: DemoMark, split: Double = 1.0): Double {
    val total = charts[symbol]?.dividends.orEmpty().filterKeys { it > from && it <= to }.values.sum()
    if (total <= 0.0 || before.price <= 0.0 || before.fx <= 0.0) return 0.0
    return total * split * after.fx / (before.price * before.fx)
}

internal fun demoHistorical(
    portfolio: DemoPortfolio, prices: DemoPrices, months: Int, end: LocalDate
): DemoPeriod {
    val start = end.minusMonths(months.toLong())
    var dividend = 0.0
    val price = demoReturn(portfolio.holdings) { symbol ->
        val before = prices.mark(symbol, start, historical = true) ?: return@demoReturn null
        val after = prices.mark(symbol, end, historical = true) ?: return@demoReturn null
        (after.price * after.fx) / (before.price * before.fx)
    }
    if (price != null) {
        for ((symbol, positions) in portfolio.holdings.groupBy { it.symbol }) {
            val before = prices.mark(symbol, start, historical = true) ?: continue
            val after = prices.mark(symbol, end, historical = true) ?: continue
            dividend += positions.sumOf { it.weight } * prices.dividendReturn(symbol, start, end, before, after)
        }
    }
    return DemoPeriod(start, end, price?.plus(dividend), if (price != null) dividend else null)
}

internal data class DemoRun(
    val started: Long,
    val holdings: List<DemoHolding>,
    val base: Map<String, DemoMark>,
    val capitalThb: Double? = null
)

internal fun DemoRun.change(prices: DemoPrices, now: LocalDate): Double? =
    demoReturn(holdings) { symbol -> liveRatio(symbol, prices, now) }?.plus(dividendChange(prices, now))

/** Dividends paid since the run started (ex-date after the start quote), as a share of the portfolio. */
internal fun DemoRun.dividendChange(prices: DemoPrices, now: LocalDate): Double =
    holdings.groupBy { it.symbol }.entries.sumOf { (symbol, positions) ->
        positions.sumOf { it.weight } * liveDividend(symbol, prices, now)
    }

private fun DemoRun.liveDividend(symbol: String, prices: DemoPrices, now: LocalDate): Double {
    val before = base[symbol] ?: return 0.0
    val after = prices.mark(symbol, now, historical = false) ?: return 0.0
    if (after.date < before.date) return 0.0
    val split = prices.charts[symbol]?.splits.orEmpty().filterKeys { it > before.date && it <= after.date }
        .values.fold(1.0) { total, ratio -> total * ratio }
    return prices.dividendReturn(symbol, before.date, after.date, before, after, split)
}

internal fun DemoRun.holdingChange(symbol: String, prices: DemoPrices, now: LocalDate): Double? =
    liveRatio(symbol, prices, now)?.minus(1.0)?.plus(liveDividend(symbol, prices, now))

private fun DemoRun.liveRatio(symbol: String, prices: DemoPrices, now: LocalDate): Double? {
    val before = base[symbol] ?: return null
    val after = prices.mark(symbol, now, historical = false) ?: return null
    if (after.date < before.date) return null
    // The saved starting quote was as traded. Apply any splits since that quote.
    val split = prices.charts[symbol]?.splits.orEmpty().filterKeys { it > before.date && it <= after.date }
        .values.fold(1.0) { total, ratio -> total * ratio }
    val ratio = (after.price * after.fx * split) / (before.price * before.fx)
    return ratio.takeIf { it.isFinite() && it > 0 }
}

private inline fun demoReturn(holdings: List<DemoHolding>, ratio: (String) -> Double?): Double? {
    if (holdings.isEmpty()) return null
    var value = 0.0
    for ((symbol, positions) in holdings.groupBy { it.symbol }) {
        val change = ratio(symbol)?.takeIf { it.isFinite() && it > 0 } ?: return null
        value += positions.sumOf { it.weight } * (change - 1.0)
    }
    return value
}

internal fun fmtDemoNumber(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)
