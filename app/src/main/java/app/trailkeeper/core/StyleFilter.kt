package app.trailkeeper.core

/**
 * Leaves symbols out of a map style. tools/build_symbols.py puts `<!--{id-->` and `<!--}-->` around everything that belongs to a symbol,
 * so its name goes with it. To the map library those are plain comments.
 */
object StyleFilter {
    private const val OPEN = "<!--{"; private const val END = "-->"; private const val CLOSE = "<!--}-->"
    fun without(xml: String, hidden: Set<String>): String {
        if (hidden.isEmpty()) return xml
        val out = StringBuilder(xml.length); var at = 0
        while (true) {
            val open = xml.indexOf(OPEN, at); if (open < 0) break
            val end = xml.indexOf(END, open); val close = xml.indexOf(CLOSE, end); if (end < 0 || close < 0) break
            out.append(xml, at, open); if (xml.substring(open + OPEN.length, end) !in hidden) out.append(xml, end + END.length, close); at = close + CLOSE.length
        }
        return out.append(xml, at, xml.length).toString()
    }
}
