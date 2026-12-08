package app.portfoliotree

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ApiException(message: String) : Exception(message)

/**
 * Market data from Alpha Vantage (US stocks and ETFs).
 * Free keys: quotes are end-of-day and the daily request quota is small.
 * To use another provider later, keep these three functions and change only this object.
 */
object AlphaVantage {
    private const val BASE = "https://www.alphavantage.co/query"

    private fun get(params: String, key: String): JSONObject {
        val url = URL("$BASE?$params&apikey=" + URLEncoder.encode(key, "UTF-8"))
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiException("ผู้ให้บริการข้อมูลตอบกลับรหัส $code")
            val j = JSONObject(body)
            if (j.has("Note") || j.has("Information")) {
                val m = j.optString("Information").ifEmpty { j.optString("Note") }
                throw ApiException("ถึงโควตาของผู้ให้บริการแล้ว หรือคีย์ API ไม่ถูกต้อง: " + m.take(140))
            }
            if (j.has("Error Message")) throw ApiException("ไม่พบสินทรัพย์นี้")
            return j
        } finally {
            c.disconnect()
        }
    }

    fun search(keywords: String, key: String): List<SearchHit> {
        val j = get("function=SYMBOL_SEARCH&keywords=" + URLEncoder.encode(keywords, "UTF-8"), key)
        val arr = j.optJSONArray("bestMatches") ?: return emptyList()
        val out = ArrayList<SearchHit>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val region = m.optString("4. region")
            val type = m.optString("3. type")
            if (region == "United States" && (type == "Equity" || type == "ETF")) {
                out.add(SearchHit(m.optString("1. symbol"), m.optString("2. name"), type))
            }
        }
        return out
    }

    fun quote(symbol: String, key: String): Quote {
        val j = get("function=GLOBAL_QUOTE&symbol=" + URLEncoder.encode(symbol, "UTF-8"), key)
        val g = j.optJSONObject("Global Quote")
        val price = g?.optString("05. price")?.toDoubleOrNull()
        val prev = g?.optString("08. previous close")?.toDoubleOrNull()
        if (g == null || price == null || prev == null) throw ApiException("ไม่พบราคาของ $symbol")
        return Quote(price, prev, g.optString("07. latest trading day"), System.currentTimeMillis())
    }

    fun fxRate(key: String): Double {
        val j = get("function=CURRENCY_EXCHANGE_RATE&from_currency=USD&to_currency=THB", key)
        val o = j.optJSONObject("Realtime Currency Exchange Rate")
        val r = o?.optString("5. Exchange Rate")?.toDoubleOrNull()
        if (r == null || r <= 0.0) throw ApiException("ดึงอัตราแลกเปลี่ยนไม่ได้")
        return r
    }

    fun dividends(symbol: String, key: String): List<DivEvent> {
        val j = get("function=DIVIDENDS&symbol=" + URLEncoder.encode(symbol, "UTF-8"), key)
        val arr = j.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<DivEvent>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val amount = e.optString("amount").toDoubleOrNull() ?: continue
            val pay = e.optString("payment_date").takeIf { it.length == 10 } ?: continue
            val ex = e.optString("ex_dividend_date").takeIf { it.length == 10 } ?: ""
            out.add(DivEvent(ex, pay, amount))
        }
        return out
    }
}

object Sync {
    private const val DAY = 86_400_000L

    /** Refreshes stale quotes and dividend calendars. Returns an error message, or null when everything succeeded. */
    suspend fun refresh(c: Context, quoteMaxAgeMs: Long): String? = withContext(Dispatchers.IO) {
        val s0 = Store.load(c)
        if (s0.apiKey.isBlank()) return@withContext "ยังไม่ได้ใส่คีย์ API ในหน้าตั้งค่า"
        val now = System.currentTimeMillis()
        var err: String? = null
        try {
            for (h in s0.holdings) {
                val q = s0.quotes[h.symbol]
                if (q == null || now - q.fetchedAt > quoteMaxAgeMs) {
                    val nq = AlphaVantage.quote(h.symbol, s0.apiKey)
                    Store.update(c) { it.copy(quotes = it.quotes + (h.symbol to nq)) }
                    delay(1200)
                }
            }
            if (!s0.fxManual && (s0.fx <= 0.0 || now - s0.fxFetchedAt > DAY)) {
                try {
                    val r = AlphaVantage.fxRate(s0.apiKey)
                    Store.update(c) { it.copy(fx = r, fxFetchedAt = now) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // FX is optional; keep going with prices
                }
                delay(1200)
            }
            for (h in s0.holdings) {
                val d = s0.divs[h.symbol]
                if (d == null || now - d.fetchedAt > 7 * DAY) {
                    val ev = AlphaVantage.dividends(h.symbol, s0.apiKey)
                    Store.update(c) { it.copy(divs = it.divs + (h.symbol to DivCache(ev, now))) }
                    delay(1200)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            err = e.message
        } catch (e: Exception) {
            err = "เชื่อมต่อผู้ให้บริการข้อมูลไม่ได้ ลองใหม่เมื่อมีอินเทอร์เน็ต"
        }
        err
    }

    /** Fetches price and dividend calendar for one newly added symbol. Returns an error message or null. */
    suspend fun fetchSymbol(c: Context, symbol: String, key: String): String? = withContext(Dispatchers.IO) {
        var err: String? = null
        try {
            val q = AlphaVantage.quote(symbol, key)
            Store.update(c) { it.copy(quotes = it.quotes + (symbol to q)) }
            delay(1200)
            val ev = AlphaVantage.dividends(symbol, key)
            Store.update(c) { it.copy(divs = it.divs + (symbol to DivCache(ev, System.currentTimeMillis()))) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            err = e.message
        } catch (e: Exception) {
            err = "เชื่อมต่อผู้ให้บริการข้อมูลไม่ได้ ลองใหม่เมื่อมีอินเทอร์เน็ต"
        }
        err
    }

    /** Fetches the USD to THB rate. Returns an error message or null. */
    suspend fun fetchFx(c: Context, key: String): String? = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext "ยังไม่ได้ใส่คีย์ API ในหน้าตั้งค่า"
        var err: String? = null
        try {
            val r = AlphaVantage.fxRate(key)
            Store.update(c) { it.copy(fx = r, fxFetchedAt = System.currentTimeMillis(), fxManual = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            err = e.message
        } catch (e: Exception) {
            err = "เชื่อมต่อผู้ให้บริการข้อมูลไม่ได้ ลองใหม่เมื่อมีอินเทอร์เน็ต"
        }
        err
    }
}
