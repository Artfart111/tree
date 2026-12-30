package app.portfoliotree
import java.io.File
fun main() {
    var same = 0; var off = 0; var weeks = 0; var wrong = 0
    File("parity.txt").forEachLine { l ->
        val p = l.split("|")
        val w = p[1].split(";").mapIndexed { i, r -> val q = r.split(",").map { it.toDouble() }; Candle(i.toLong(), q[0], q[1], q[2], q[3], q[4]) }
        val s = Stages.of(w)
        val mine = s?.weeks?.joinToString("") ?: ""
        val d = if (mine.length == p[2].length) mine.indices.count { mine[it] != p[2][it] } else 9999
        weeks += p[2].length; wrong += d
        if (d == 0 && Math.abs(s!!.swing - p[3].toDouble()) < 1e-5) same++ else { off++; println("PAR differs ${p[0]} $d of ${p[2].length} now ${mine.lastOrNull()} vs ${p[2].last()}") }
        if (p[0] in listOf("NVDA", "NVO", "XLE", "GLD", "BTC-USD", "MDLZ")) println("PAR ${p[0]} stage ${s?.now} since ${s?.since} next ${s?.next} ${s?.passed} rsi ${s?.rsi?.toInt()} ${s?.rsiLow?.toInt()}-${s?.rsiHigh?.toInt()} flow ${s?.flow}")
    }
    println("PAR same $same differs $off weeks $weeks wrong $wrong")
}
