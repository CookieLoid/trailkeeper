package app.trailkeeper.core

import org.json.JSONArray
import org.json.JSONObject

/** How much someone knows already. It picks sensible starting settings and what the guide shows first. */
enum class Experience(private val text: String, private val about: String, val level: Level, val walkKmh: Int) {
    NEW(key("New to hiking"), key("Clear explanations and easy trails to start with."), Level.EASY, 3),
    REGULAR(key("I hike regularly"), key("Mountain trails and multi-day treks."), Level.MOUNTAIN, 4),
    ALPINE(key("I go mountaineering"), key("Alpine routes, glaciers and via ferratas."), Level.DEMANDING, 4);
    val label get() = tr(text); val detail get() = tr(about)
}

data class GuidePart(val title: String, val points: List<String>)
data class Article(val id: String, val group: String, val title: String, val intro: String, val levels: Set<Experience>, val urgent: Boolean, val keys: List<String>, val parts: List<GuidePart>, val sources: List<Source>)
data class PackItem(val id: String, val text: String, val why: String)
data class PackList(val id: String, val title: String, val detail: String, val items: List<PackItem>)

/** The guide and the packing lists, shipped with the app so they always work offline. */
class Guide(json: String) {
    val checked: String; val articles: List<Article>; val packs: List<PackList>
    /** What to read first, for each kind of hiker. */
    val start: Map<Experience, List<String>>
    init {
        val o = JSONObject(json); fun said(t: String) = Words.content(t)
        checked = said(o.getString("checked"))
        fun <T> JSONArray.map(f: (JSONObject) -> T) = (0 until length()).map { f(getJSONObject(it)) }
        fun JSONArray.texts() = (0 until length()).map { getString(it) }
        articles = o.getJSONArray("articles").map { a ->
            Article(a.getString("id"), said(a.getString("group")), said(a.getString("title")), said(a.getString("intro")), a.getJSONArray("levels").texts().map { Experience.valueOf(it) }.toSet(), a.optBoolean("urgent"), a.getJSONArray("keys").texts().map(::said),
                a.getJSONArray("parts").map { GuidePart(said(it.getString("title")), it.getJSONArray("points").texts().map(::said)) }, a.getJSONArray("sources").map { Source(it.getString("title"), it.getString("url")) })
        }
        start = o.getJSONObject("start").let { s -> Experience.entries.associateWith { s.getJSONArray(it.name).texts() } }
        packs = o.getJSONArray("packs").map { p ->
            val id = p.getString("id")
            PackList(id, said(p.getString("title")), said(p.getString("detail")), p.getJSONArray("items").texts().map { t -> val (a, b) = (t.split("|", limit = 2) + "").take(2); /* What you ticked is remembered in English, so it survives another language. */ PackItem("$id:$a", said(a), said(b)) })
        }
    }
    fun article(id: String) = articles.find { it.id == id }
}
