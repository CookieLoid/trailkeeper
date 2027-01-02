package app.trailkeeper.data

import app.trailkeeper.core.MapSymbol
import app.trailkeeper.core.Symbols

/** Every symbol has its own switch. Some also sit in a layer of the map, such as shops, so turning one on may need its layer too. */
object Switches {
    /** Is this layer of the map style drawn, with these settings? */
    fun layer(layers: Set<MapLayer>): (String) -> Boolean = { id -> of(id)?.let { it in layers } ?: true }
    private fun of(id: String) = MapLayer.entries.find { id in it.ids }
    fun on(s: MapSymbol, all: Symbols, style: MapStyle, o: Options) = s.id !in o.hidden && all.shows(s, style.name, layer(o.layers))

    /** Turns symbols on or off. When a whole layer was off, only these come on and the rest of that layer stays off. */
    fun set(ids: Set<String>, show: Boolean, all: Symbols, o: Options): Options {
        if (!show) return o.copy(hidden = o.hidden + ids)
        val need = ids.mapNotNull { id -> val l = all.layers(o.style.name, id); if (l.isEmpty() || l.any(layer(o.layers))) null else l.firstNotNullOfOrNull(::of) }.toSet()
        if (need.isEmpty()) return o.copy(hidden = o.hidden - ids)
        val layers = o.layers + need; val rest = all.all.filter { s -> s.id !in ids && MapStyle.entries.any { m -> all.shows(s, m.name, layer(layers)) && !all.shows(s, m.name, layer(o.layers)) } }.map { it.id }
        return o.copy(hidden = o.hidden - ids + rest, layers = layers)
    }
    /** Turns a layer on or off. Coming back on, it would stay empty if all of its symbols are off, so then those come back too. */
    fun set(l: MapLayer, show: Boolean, all: Symbols, o: Options): Options {
        if (!show) return o.copy(layers = o.layers - l)
        val own = all.all.filter { s -> MapStyle.entries.any { m -> all.layers(m.name, s.id).any { it in l.ids } } }.map { it.id }.toSet()
        return o.copy(layers = o.layers + l, hidden = if (own.isNotEmpty() && o.hidden.containsAll(own)) o.hidden - own else o.hidden)
    }
    fun everything(o: Options) = o.copy(hidden = emptySet(), layers = o.layers + MapLayer.trekking)
}
