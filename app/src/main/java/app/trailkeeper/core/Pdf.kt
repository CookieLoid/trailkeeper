package app.trailkeeper.core

import java.io.Closeable
import java.io.OutputStream
import java.util.Locale
import kotlin.math.abs

/**
 * Writes a PDF straight to a file, so even a wall map never has to fit in memory. Measures are in millimetres from the top left of the page,
 * which keeps the scale of a map exact. Pictures are stored as JPEG, text in the standard fonts every reader has.
 */
class Pdf(private val out: OutputStream) : Closeable {
    private var at = 0L; private val places = ArrayList<Long>(); private val pages = ArrayList<Int>()
    enum class Align { LEFT, CENTER, RIGHT }

    init { repeat(5) { places.add(0) }; raw("%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n") }
    private fun raw(b: ByteArray) { out.write(b); at += b.size }
    private fun raw(s: String) = raw(s.toByteArray(Charsets.ISO_8859_1))
    private fun start(id: Int) { places[id - 1] = at; raw("$id 0 obj\n") }
    private fun next(): Int { places.add(0); return places.size }

    /** Stores a picture and returns its number, to be used on one or more pages. */
    fun image(jpeg: ByteArray, width: Int, height: Int): Int {
        val id = next(); start(id)
        raw("<</Type/XObject/Subtype/Image/Width $width/Height $height/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${jpeg.size}>>\nstream\n"); raw(jpeg); raw("\nendstream\nendobj\n")
        return id
    }

    fun page(width: Double, height: Double, draw: Ink.() -> Unit) {
        val ink = Ink(height).apply(draw); val body = ink.code.toString().toByteArray(CP); val content = next(); start(content)
        raw("<</Length ${body.size}>>\nstream\n"); raw(body); raw("\nendstream\nendobj\n"); val id = next(); start(id); pages.add(id)
        raw("<</Type/Page/Parent 2 0 R/MediaBox[0 0 ${n(width * PT)} ${n(height * PT)}]/Contents $content 0 R/Resources<</Font<</F1 3 0 R/F2 4 0 R>>/XObject<<${ink.used.joinToString("") { "/I$it $it 0 R" }}>>>>>>\nendobj\n")
    }

    override fun close() = out.use {
        start(1); raw("<</Type/Catalog/Pages 2 0 R/ViewerPreferences<</PrintScaling/None>>>>\nendobj\n")
        start(2); raw("<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>\nendobj\n")
        for ((id, font) in listOf(3 to "Helvetica", 4 to "Helvetica-Bold")) { start(id); raw("<</Type/Font/Subtype/Type1/BaseFont/$font/Encoding/WinAnsiEncoding>>\nendobj\n") }
        start(5); raw("<</Producer(Trailkeeper)>>\nendobj\n")
        val table = at; raw("xref\n0 ${places.size + 1}\n0000000000 65535 f \n"); places.forEach { raw(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        raw("trailer\n<</Size ${places.size + 1}/Root 1 0 R/Info 5 0 R>>\nstartxref\n$table\n%%EOF\n"); out.flush()
    }

    /** What you can draw on a page. Colours are 0xRRGGBB. */
    class Ink internal constructor(private val height: Double) {
        internal val code = StringBuilder(); internal val used = LinkedHashSet<Int>()
        private fun x(v: Double) = n(v * PT); private fun y(v: Double) = n((height - v) * PT)
        private fun rgb(c: Int) = "${n((c shr 16 and 255) / 255.0)} ${n((c shr 8 and 255) / 255.0)} ${n((c and 255) / 255.0)}"

        fun image(id: Int, left: Double, top: Double, w: Double, h: Double) { used.add(id); code.append("q ${n(w * PT)} 0 0 ${n(h * PT)} ${x(left)} ${y(top + h)} cm /I$id Do Q\n") }
        fun fill(left: Double, top: Double, w: Double, h: Double, color: Int) { code.append("${rgb(color)} rg ${x(left)} ${y(top + h)} ${n(w * PT)} ${n(h * PT)} re f\n") }
        fun box(left: Double, top: Double, w: Double, h: Double, color: Int, line: Double) { code.append("${rgb(color)} RG ${n(line * PT)} w [] 0 d ${x(left)} ${y(top + h)} ${n(w * PT)} ${n(h * PT)} re S\n") }
        fun line(x1: Double, y1: Double, x2: Double, y2: Double, color: Int, line: Double) = path(listOf(x1 to y1, x2 to y2), color, line)
        fun path(p: List<Pair<Double, Double>>, color: Int, line: Double, round: Boolean = false) {
            if (p.size < 2) return; val k = if (round) 1 else 0; code.append("${rgb(color)} RG ${n(line * PT)} w [] 0 d $k J $k j ")
            p.forEachIndexed { i, (a, b) -> code.append(x(a)).append(' ').append(y(b)).append(if (i == 0) " m " else " l ") }; code.append("S\n")
        }
        /** Everything drawn in [inside] stays within this box. */
        fun clip(left: Double, top: Double, w: Double, h: Double, inside: Ink.() -> Unit) { code.append("q ${x(left)} ${y(top + h)} ${n(w * PT)} ${n(h * PT)} re W n\n"); inside(); code.append("Q\n") }
        /** [size] is the height of the letters in millimetres, and [top] the line they stand on. */
        fun text(s: String, left: Double, base: Double, size: Double, bold: Boolean = false, color: Int = 0x161616, align: Align = Align.LEFT, halo: Boolean = false) {
            val t = s.map { if (CP.newEncoder().canEncode(it)) it else '?' }.joinToString("").replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)"); val from = left - when (align) { Align.LEFT -> 0.0; Align.CENTER -> width(s, size, bold) / 2; Align.RIGHT -> width(s, size, bold) }
            fun put(mode: String) { code.append("BT /F${if (bold) 2 else 1} ${n(size * PT)} Tf $mode ${x(from)} ${y(base)} Td ($t) Tj ET\n") }
            if (halo) put("1 Tr 1 1 1 RG ${n(size * 0.22 * PT)} w 1 j"); put("0 Tr ${rgb(color)} rg")
        }
        /** Breaks [s] into lines of at most [max] and returns where the next line would stand. */
        fun block(s: String, left: Double, base: Double, size: Double, max: Double, bold: Boolean = false, color: Int = 0x161616): Double {
            var line = ""; var at = base
            for (w in s.split(' ')) { val more = if (line.isEmpty()) w else "$line $w"; if (width(more, size, bold) > max && line.isNotEmpty()) { text(line, left, at, size, bold, color); at += size * 1.25; line = w } else line = more }
            if (line.isNotEmpty()) { text(line, left, at, size, bold, color); at += size * 1.25 }
            return at
        }
    }

    companion object {
        private val CP = charset("windows-1252")
        /** Points in a millimetre. */
        private const val PT = 72 / 25.4
        private fun n(v: Double): String { val k = Math.round(abs(v) * 1000); val s = if (v < 0 && k != 0L) "-" else ""; return if (k % 1000 == 0L) "$s${k / 1000}" else s + "${k / 1000}." + (k % 1000).toString().padStart(3, '0').trimEnd('0') }
        /** Widths of the letters of Helvetica, from the space on. */
        private val WIDTH = intArrayOf(278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556, 333,
            556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584)
        fun width(s: String, size: Double, bold: Boolean = false) = s.sumOf { WIDTH.getOrElse(it.code - 32) { 556 } } * size / 1000 * if (bold) 1.06 else 1.0
    }
}
