package app.portfoliotree

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One US-listed ETF from the cloud's market scan: price, Stage and DCA Zone only, no score. */
class MarketRow(val sym: String, val name: String, val price: Double, val stage: Int, val dca: Boolean)

class MarketScan(val rows: List<MarketRow>, val at: Long)

object MarketStore {
    private const val CLOUD = "https://raw.githubusercontent.com/Artfart111/tree/fund-data/market.json"

    private fun file(c: Context) = File(c.applicationContext.filesDir, "market.json")

    private fun parse(raw: String): MarketScan? = try {
        val o = JSONObject(raw)
        val a = o.getJSONArray("rows")
        MarketScan((0 until a.length()).map { i -> a.getJSONArray(i).let { MarketRow(it.getString(0), it.getString(1), it.getDouble(2), it.getInt(3), it.getBoolean(4)) } }, o.getLong("at"))
    } catch (e: Exception) { null }

    fun load(c: Context): MarketScan? = try { parse(file(c).readText()) } catch (e: Exception) { null }

    /** Downloads the newest list (about 60 KB); null when it cannot be read, so the stored one stays. */
    fun fetch(c: Context): MarketScan? = try {
        val conn = URL(CLOUD + "?t=" + System.currentTimeMillis() / 60_000).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 30000
        try {
            if (conn.responseCode !in 200..299) null else {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                parse(raw)?.takeIf { it.rows.isNotEmpty() }?.also { file(c).writeText(raw) }
            }
        } finally { conn.disconnect() }
    } catch (e: Exception) { null }
}
