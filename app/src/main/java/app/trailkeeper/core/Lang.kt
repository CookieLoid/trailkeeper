package app.trailkeeper.core

import org.json.JSONObject
import java.util.Locale

/** The languages of the app. [label] is the name in the language itself, so you can always find your way back. */
enum class Lang(val code: String, val label: String, val locale: Locale) {
    EN("en", "English", Locale.UK), NL("nl", "Nederlands", Locale.forLanguageTag("nl-BE")), FR("fr", "Français", Locale.FRANCE), DE("de", "Deutsch", Locale.GERMANY);
    companion object {
        fun of(code: String?) = entries.find { it.code == code }
        /** The language of the phone, or English when the app does not speak it. */
        fun phone() = of(Locale.getDefault().language) ?: EN
    }
}

/**
 * Every text is written in English in the code, and that text is the key to its translation in assets/lang. So nothing is ever missing: without a translation it shows English.
 * The guide, rules and symbols are large and only needed later, so those wait in a second file until something asks for them.
 */
object Words {
    @Volatile var lang = Lang.EN; private set
    @Volatile private var ui: Map<String, String> = emptyMap()
    @Volatile private var content: Lazy<Map<String, String>> = lazyOf(emptyMap())
    /** [read] gives the text of a file in the folder with languages. */
    fun use(l: Lang, read: (String) -> String) {
        ui = if (l == Lang.EN) emptyMap() else map(read("${l.code}.json"))
        content = if (l == Lang.EN) lazyOf(emptyMap()) else lazy { map(read("${l.code}-content.json")) }
        lang = l
    }
    private fun map(json: String): Map<String, String> { val o = JSONObject(json); return HashMap<String, String>(o.length() * 2).also { m -> o.keys().forEach { k -> m[k] = o.getString(k) } } }
    fun ui(text: String) = ui[text] ?: text
    fun content(text: String) = content.value[text] ?: text
}

/** The text in the chosen language. {0} and {1} are filled in with [args]. */
fun tr(text: String, vararg args: Any?): String {
    var t = Words.ui(text); args.forEachIndexed { i, a -> t = t.replace("{$i}", a.toString()) }; return t
}
/** Marks a text that is translated later, when it is shown. */
fun key(text: String) = text
