package app.portfoliotree

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** One S&P 500 stock from stocks.json (built daily by scripts/stock_scan.py). */
data class SpRow(
    val sym: String, val name: String, val sector: String, val industry: String, val group: String, val why: String,
    val price: Double?, val pe: Double?, val pb: Double?, val roe: Double?, val de: Double?, val margin: Double?,
    val growth: Double?, val revG: Double?, val yld: Double?, val beta: Double?, val mcap: Double?, val upside: Double?,
    val emaDist: Double?, val emaDistW: Double?, val ema: Double?, val emaW: Double?,
    val fund: Double?, val peRef: Double?, val score: Double?, val scoreW: Double?
) {
    fun scoreFor(weekly: Boolean): Double? = if (weekly && emaDistW != null && scoreW != null) scoreW else score
    fun distFor(weekly: Boolean): Double? = if (weekly && emaDistW != null) emaDistW else emaDist
}

data class SpScan(val rows: List<SpRow>, val at: Long)

private fun JSONObject.d(k: String): Double? = if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }

object SpStore {
    private const val URL_CLOUD = "https://raw.githubusercontent.com/Artfart111/tree/fund-data/stocks.json"
    private const val MAX_AGE = 20 * 3_600_000L
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("funds", Context.MODE_PRIVATE)

    fun load(c: Context): SpScan? = prefs(c).getString("sp", null)?.let { parse(it) }
    fun stale(s: SpScan?): Boolean = s == null || System.currentTimeMillis() - s.at > MAX_AGE

    /** Folded groups. First time: only Growth is open so the long lists do not bury the screen. */
    fun folds(c: Context): Set<String> = prefs(c).getStringSet("spFolds", null)?.toSet() ?: setOf("Defensive", "Value")
    fun setFolds(c: Context, v: Set<String>) { prefs(c).edit().putStringSet("spFolds", v).apply() }

    fun parse(raw: String): SpScan? = try {
        val o = JSONObject(raw)
        val a = o.getJSONArray("rows")
        val rows = (0 until a.length()).map { i ->
            val r = a.getJSONObject(i)
            SpRow(
                r.optString("sym"), r.optString("name"), r.optString("sector"), r.optString("industry"),
                r.optString("group"), r.optString("why"),
                r.d("price"), r.d("pe"), r.d("pb"), r.d("roe"), r.d("de"), r.d("margin"), r.d("growth"), r.d("revG"),
                r.d("yld"), r.d("beta"), r.d("mcap"), r.d("upside"), r.d("emaDist"), r.d("emaDistW"), r.d("ema"), r.d("emaW"),
                r.d("fund"), r.d("peRef"), r.d("score"), r.d("scoreW")
            )
        }
        SpScan(rows, o.optLong("at", 0L))
    } catch (e: Exception) {
        null
    }

    /** Downloads stocks.json; returns an error text or null. */
    suspend fun refresh(c: Context): String? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(URL_CLOUD + "?t=" + System.currentTimeMillis() / 600_000).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 40000
            try {
                if (conn.responseCode !in 200..299) return@withContext "ยังไม่มีข้อมูลหุ้นบนคลาวด์ (รหัส ${conn.responseCode})"
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val s = parse(raw)
                if (s == null || s.rows.isEmpty()) return@withContext "ข้อมูลหุ้นบนคลาวด์อ่านไม่ได้"
                prefs(c).edit().putString("sp", raw).apply()
                null
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "โหลดข้อมูลหุ้นไม่สำเร็จ ตรวจอินเทอร์เน็ตแล้วลองรีเฟรช"
        }
    }
}

private val SP_GROUPS = listOf(
    Triple("Growth", "Growth · หุ้นเติบโต", "รายได้/กำไรโตเร็วกว่าตลาด"),
    Triple("Defensive", "Defensive · หุ้นป้องกันตัว", "สินค้าจำเป็น สุขภาพ สาธารณูปโภค"),
    Triple("Value", "Value · หุ้นคุณค่า", "ราคาถูก ปันผล เติบโตปานกลาง")
)

private val SP_SECTOR_TH = mapOf(
    "Information Technology" to "เทคโนโลยี", "Communication Services" to "สื่อสาร", "Consumer Discretionary" to "สินค้าฟุ่มเฟือย",
    "Consumer Staples" to "สินค้าจำเป็น", "Energy" to "พลังงาน", "Financials" to "การเงิน", "Health Care" to "สุขภาพ",
    "Industrials" to "อุตสาหกรรม", "Materials" to "วัสดุ", "Real Estate" to "อสังหาฯ", "Utilities" to "สาธารณูปโภค"
)

private fun bigUsd(x: Double?): String = when {
    x == null -> "–"
    x >= 1e12 -> String.format(Locale.US, "$%.2fT", x / 1e12)
    x >= 1e9 -> String.format(Locale.US, "$%.1fB", x / 1e9)
    else -> String.format(Locale.US, "$%.0fM", x / 1e6)
}

@Composable
fun StocksTab(ctx: Context, onDetail: (Boolean) -> Unit) {
    var scan by remember { mutableStateOf(SpStore.load(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var sector by remember { mutableStateOf<String?>(null) }
    var weekly by remember { mutableStateOf(FundStore.weekly(ctx)) }
    var folded by remember { mutableStateOf(SpStore.folds(ctx)) }
    val scope = rememberCoroutineScope()

    val run: () -> Unit = {
        if (!busy) {
            busy = true
            status = null
            scope.launch {
                status = SpStore.refresh(ctx)
                scan = SpStore.load(ctx)
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { if (SpStore.stale(scan)) run() }

    val all = scan?.rows ?: emptyList()
    val picked = open?.let { s -> all.firstOrNull { it.sym == s } }
    LaunchedEffect(picked != null) { onDetail(picked != null) }

    if (picked != null) {
        val grp = all.filter { it.group == picked.group }.sortedByDescending { it.scoreFor(weekly) ?: -1.0 }
        BackHandler { open = null }
        StockDetail(picked, grp.indexOf(picked) + 1, grp.size, weekly) { open = null }
        return
    }

    val q = query.trim()
    val searching = q.isNotEmpty()
    fun matches(r: SpRow) = (sector == null || r.sector == sector) &&
        (q.isEmpty() || r.sym.contains(q, ignoreCase = true) || r.name.contains(q, ignoreCase = true))

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("หุ้น S&P 500", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = F_INK)
                    Text(
                        if (scan != null) "อัปเดต " + fTime(scan!!.at) + " · อัปเดตเองวันละครั้ง" else "ยังไม่มีข้อมูล",
                        fontSize = 12.sp, color = F_MUTED
                    )
                }
                TextButton(run, enabled = !busy) { Text(if (busy) "กำลังโหลด…" else "↻ รีเฟรช") }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (weekly) "EMA200 รายสัปดาห์" else "EMA200 รายวัน", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
                    Text("สวิตช์เดียวกับหน้ากองทุน ETF", fontSize = 11.sp, color = F_MUTED)
                }
                Switch(checked = weekly, onCheckedChange = { weekly = it; FundStore.setWeekly(ctx, it) })
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("ค้นหา เช่น NVDA หรือ Apple") }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            val sectors = all.map { it.sector }.distinct().sorted()
            if (sectors.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf<String?>(null).plus(sectors).forEach { s ->
                        val on = sector == s
                        Text(
                            if (s == null) "ทุกหมวด" else SP_SECTOR_TH[s] ?: s, fontSize = 13.sp,
                            color = if (on) Color.White else F_INK,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) F_NAVY else F_CARD)
                                .clickable { sector = s }.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            if (status != null) Text(status.orEmpty(), fontSize = 13.sp, color = F_ORANGE, modifier = Modifier.padding(top = 6.dp))
            if (all.isEmpty() && busy) {
                Row(Modifier.fillMaxWidth().padding(32.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(color = F_NAVY) }
            }
            if (all.isEmpty() && !busy) {
                Text("ยังไม่มีข้อมูลหุ้น กดรีเฟรช ถ้าเพิ่งเพิ่มฟีเจอร์นี้ ข้อมูลจะมาหลังรอบสแกนบนคลาวด์รอบแรก", fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 8.dp))
            }
        }
        SP_GROUPS.forEach { (key, title, hint) ->
            val full = all.filter { it.group == key }.sortedByDescending { it.scoreFor(weekly) ?: -1.0 }
            if (full.isEmpty()) return@forEach
            val shown = full.filter { matches(it) }
            val isOpen = searching || key !in folded
            if (searching && shown.isEmpty()) return@forEach
            item(key = "head-$key") {
                FoldHead(title, hint, shown.size, isOpen) {
                    folded = if (key in folded) folded - key else folded + key
                    SpStore.setFolds(ctx, folded)
                }
            }
            items(if (isOpen) shown else emptyList(), key = { "$key-${it.sym}" }) { r ->
                val rank = full.indexOf(r) + 1
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(F_CARD)
                        .clickable { open = r.sym }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("$rank", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = F_MUTED, modifier = Modifier.width(30.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.sym + " · " + r.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = F_INK, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((SP_SECTOR_TH[r.sector] ?: r.sector) + " · " + r.industry, fontSize = 12.sp, color = F_MUTED, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            emaLabel(weekly, r.emaDistW != null) + " " + fPct(r.distFor(weekly)) + " · P/E " + fNum(r.pe) + " (กลาง " + fNum(r.peRef) + ")",
                            fontSize = 12.sp, color = F_MUTED
                        )
                        Text("คะแนนพื้นฐาน " + fScore(r.fund) + " · ราคา " + fUsd(r.price), fontSize = 12.sp, color = F_MUTED)
                    }
                    ScoreChip(r.scoreFor(weekly))
                }
            }
        }
        item {
            Text(
                "หุ้นทุกตัวถูกจัดเข้า 1 กลุ่ม: Defensive = หมวดสินค้าจำเป็น สุขภาพ สาธารณูปโภค ส่วนที่เหลือแบ่ง Growth/Value จากเปอร์เซ็นไทล์ของการเติบโต (รายได้ กำไร) เทียบกับความถูก (P/E P/B ปันผล) " +
                    "คะแนนรวม 0–100 = P/E เทียบค่ากลางของกลุ่มเดียวกัน 35% + พื้นฐานงบการเงิน (หนี้ต่อทุน อัตรากำไร การเติบโตของกำไร ROE เทียบอันดับในกลุ่มเดียวกัน) 35% + ระยะห่างจากเส้น EMA 200 30% " +
                    "หุ้นกำไรติดลบไม่มี P/E จึงไม่นับส่วนนี้ · กลุ่มการเงินไม่ใช้หนี้/ทุน · ข้อมูลจาก Yahoo Finance (ฟรี ไม่เป็นทางการ อาจผิดหรือล่าช้า) ไม่ใช่คำแนะนำการลงทุน",
                fontSize = 11.sp, color = F_MUTED, lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}

@Composable
private fun StockDetail(r: SpRow, rank: Int, total: Int, weekly: Boolean, onBack: () -> Unit) {
    val wUsed = weekly && r.emaDistW != null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            TextButton(onBack) { Text("‹ กลับ") }
            Text(r.sym, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = F_INK)
            Text(r.name, fontSize = 15.sp, color = F_INK)
            Text(r.group + " · " + (SP_SECTOR_TH[r.sector] ?: r.sector) + " · " + r.industry, fontSize = 13.sp, color = F_MUTED)
            Text(
                "อันดับ $rank จาก $total ในกลุ่ม ${r.group} · คะแนนรวม " + fScore(r.scoreFor(weekly)) + "/100",
                fontSize = 13.sp, color = F_BLUE, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(F_CARD).padding(16.dp)) {
                Text("ทำไมจัดอยู่กลุ่ม ${r.group}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK)
                Text(r.why, fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(F_CARD).padding(16.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (wUsed) "ราคาเทียบเส้น EMA 200 สัปดาห์" else "ราคาเทียบเส้น EMA 200 วัน", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = F_INK, modifier = Modifier.weight(1f))
                    Text(fPct(r.distFor(weekly)), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if ((r.distFor(weekly) ?: 0.0) < 0) F_BLUE else F_ORANGE)
                }
                Text("ราคา " + fUsd(r.price) + " · EMA200 " + fUsd(if (wUsed) r.emaW else r.ema), fontSize = 12.sp, color = F_MUTED, modifier = Modifier.padding(top = 4.dp))
                Text("ต่ำกว่าเส้น = ถูกเชิงเทคนิค · สูงกว่าเส้นมาก = ราคาวิ่งนำไปแล้ว", fontSize = 12.sp, color = F_MUTED)
            }
            Text("ตัวชี้วัด", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = F_INK, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            MetricRow(
                { Metric("P/E", fNum(r.pe), if (r.pe == null) "กำไรติดลบหรือไม่มีข้อมูล" else "ราคาเทียบกำไร", it) },
                { Metric("P/E กลางของกลุ่ม", fNum(r.peRef), "ต่ำกว่านี้ = ถูกกว่า", it) }
            )
            MetricRow(
                { Metric("P/B", fNum(r.pb), "ราคาเทียบมูลค่าบัญชี", it) },
                { Metric("ROE", fPlain(r.roe), "ดีถ้า 15% ขึ้นไป", it) }
            )
            MetricRow(
                { Metric("หนี้/ทุน", r.de?.let { String.format(Locale.US, "%.2f", it) } ?: "–", "ต่ำ = มั่นคง (กลุ่มการเงินไม่ใช้)", it) },
                { Metric("อัตรากำไรสุทธิ", fPlain(r.margin), "กำไรต่อรายได้", it) }
            )
            MetricRow(
                { Metric("กำไรโต", fPct(r.growth), "เทียบปีก่อน", it) },
                { Metric("รายได้โต", fPct(r.revG), "เทียบปีก่อน", it) }
            )
            MetricRow(
                { Metric("ปันผล", fPlain(r.yld), "ต่อปี", it) },
                { Metric("ราคาเป้าหมายนักวิเคราะห์", fPct(r.upside), "ส่วนต่างจากราคาปัจจุบัน", it) }
            )
            MetricRow(
                { Metric("คะแนนพื้นฐาน", fScore(r.fund), "อันดับเทียบในกลุ่ม", it) },
                { Metric("มูลค่าตลาด", bigUsd(r.mcap), "Beta " + fNum(r.beta), it) }
            )
            Text(
                "คะแนนนี้บอกแค่ว่าตัวเลขเทียบกับหุ้นกลุ่มเดียวกันเป็นอย่างไร ไม่ได้ทำนายราคา ข้อมูลจาก Yahoo Finance อาจผิดหรือล่าช้า ไม่ใช่คำแนะนำการลงทุน",
                fontSize = 11.sp, color = F_MUTED, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}
