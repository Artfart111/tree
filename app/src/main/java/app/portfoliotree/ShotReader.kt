package app.portfoliotree

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/** Finds stock and ETF symbols in screenshots of a broker app. The text is read on the phone; pictures are not sent anywhere. */
object ShotReader {
    class Line(val text: String, val left: Int, val top: Int, val bottom: Int)
    /** [sure]: stands in the column of symbols, so it is ticked from the start. */
    class Found(val sym: String, val sure: Boolean)

    /** Words in capitals that broker apps print around the holdings. */
    private val WORDS = setOf(
        "USD", "THB", "BAHT", "HKD", "XD", "XR", "XW", "XM", "ALL", "AII", "ETF", "ETFS", "US", "TH", "HK", "SET", "NAV", "PL", "P", "L", "FX", "DCA", "DR", "DRX",
        "BUY", "SELL", "TOTAL", "CASH", "PORT", "PORTS", "MY", "OK", "AM", "PM", "LTE", "VOLTE", "TRUE-H", "AIS", "DTAC", "WIFI", "NYSE", "NASDAQ", "LIVE", "NEW", "TOP", "MAX", "YTD"
    )
    private val SHAPE = Regex("[A-Z]{1,6}([.-][A-Z]{1,2})?")
    /** What a text reader makes of capitals: l and 1 for I, 0 for O. */
    private val ALMOST = Regex("[A-Z][A-Zl10|]{1,5}")
    private val AMOUNT = Regex("[0-9][0-9,]*[.][0-9]+.*")

    fun read(c: Context, pictures: List<Uri>): List<Found> {
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val out = LinkedHashMap<String, Boolean>()
            for (p in pictures) {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                c.contentResolver.openInputStream(p)?.use { BitmapFactory.decodeStream(it, null, size) }
                val w = size.outWidth
                val h = size.outHeight
                val lines = ArrayList<Line>()
                fun read(image: InputImage, from: Int, to: Int, last: Boolean) {
                    for (l in Tasks.await(reader.process(image)).textBlocks.flatMap { it.lines }) {
                        val box = l.boundingBox ?: continue
                        // text cut in half at an edge is whole in the next piece
                        if ((from > 0 && box.top < 4) || (!last && box.bottom > to - from - 4)) continue
                        lines.add(Line(l.text.trim(), box.left, box.top + from, box.bottom + from))
                    }
                }
                var width = w
                if (w > 0 && h > w * 3) {
                    // a long scrolled screenshot is read in pieces, or its text would be shrunk until unreadable
                    val region = c.contentResolver.openInputStream(p)!!.use { @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(it, false)!! }
                    var top = 0
                    while (top < h) {
                        val end = minOf(h, top + w * 2)
                        read(InputImage.fromBitmap(region.decodeRegion(Rect(0, top, w, end), null), 0), top, end, end == h)
                        if (end == h) break
                        top = end - w / 5
                    }
                    region.recycle()
                } else {
                    val image = InputImage.fromFilePath(c, p)
                    width = image.width
                    read(image, 0, image.height, true)
                }
                for (f in symbols(lines, width)) out[f.sym] = f.sure || out[f.sym] == true
            }
            return out.map { Found(it.key, it.value) }
        } finally { reader.close() }
    }

    internal fun clean(s: String): String? {
        val t = if (SHAPE.matches(s)) s else if (ALMOST.matches(s)) s.replace('l', 'I').replace('1', 'I').replace('|', 'I').replace('0', 'O') else return null
        return if (t in WORDS || s.uppercase() in WORDS) null else t.replace('.', '-')
    }

    fun symbols(lines: List<Line>, width: Int): List<Found> {
        // a symbol stands alone on its line, or is followed only by amounts
        val hits = lines.mapNotNull { l ->
            val w = l.text.split(Regex("\\s+"))
            val s = clean(w[0]) ?: return@mapNotNull null
            if (w.drop(1).all { it.any(Char::isDigit) }) Pair(s, l) else null
        }
        if (hits.isEmpty()) return emptyList()
        fun near(a: Line, b: Line) = abs(a.left - b.left) <= width * 0.025
        fun amountBeside(l: Line) = l.text.contains(' ') || lines.any { o ->
            o !== l && o.left > l.left && AMOUNT.containsMatchIn(o.text) && (o.top + o.bottom) / 2 in (l.top - (l.bottom - l.top) / 2)..(l.bottom + (l.bottom - l.top) / 2)
        }
        // the column most of the symbols with an amount beside them stand in
        val column = hits.filter { amountBeside(it.second) }.maxByOrNull { h -> hits.count { near(h.second, it.second) && amountBeside(it.second) } }?.second
        return hits.sortedBy { it.second.top }.map { (s, l) -> Found(s, if (column != null) near(l, column) && amountBeside(l) else hits.count { near(l, it.second) } * 2 > hits.size) }
    }
}
