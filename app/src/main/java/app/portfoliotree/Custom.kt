package app.portfoliotree

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Rows with this parent are the funds and stocks the user picked through the search box. */
internal const val CUSTOM_PARENT = "CUSTOM"
internal const val CUSTOM_MAX = 100

data class CustomPick(val sym: String, val name: String, val isEtf: Boolean)

object CustomStore {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("funds", Context.MODE_PRIVATE)

    fun load(c: Context): List<CustomPick> {
        val raw = prefs(c).getString("custom", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val sym = o.optString("sym")
                if (sym.isBlank()) null else CustomPick(sym, o.optString("name", sym), o.optBoolean("etf", true))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(c: Context, list: List<CustomPick>) {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().put("sym", p.sym).put("name", p.name).put("etf", p.isEtf))
        prefs(c).edit().putString("custom", a.toString()).apply()
    }

    /** False when it is already there or the list is full. */
    @Synchronized
    fun add(c: Context, p: CustomPick): Boolean {
        val cur = load(c)
        if (cur.size >= CUSTOM_MAX || cur.any { it.sym.equals(p.sym, ignoreCase = true) }) return false
        save(c, cur + p)
        return true
    }

    @Synchronized
    fun remove(c: Context, sym: String) = save(c, load(c).filterNot { it.sym == sym })
}
