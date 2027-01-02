package app.trailkeeper.core

/** What the symbols of OpenTopoMap mean. Its pictures are finished, so they cannot change, but they can be explained. [file] is a picture in assets/otm. */
class OnlineSymbol(val file: String, private val text: String) { val name get() = tr(text) }
object OnlineSymbols {
    val all: List<Pair<String, List<OnlineSymbol>>> = listOf(
        key("On the trail") to listOf(OnlineSymbol("fussweg_t12", key("Path T1 or T2, or no difficulty known")), OnlineSymbol("fussweg_t34", key("Path T3 or T4, demanding")), OnlineSymbol("fussweg_t56", key("Path T5 or T6, for experienced climbers")),
            OnlineSymbol("gipfel", key("Summit")), OnlineSymbol("gipfelkreuz", key("Summit with a cross")), OnlineSymbol("sattel", key("Mountain pass")), OnlineSymbol("aussichtspunkt", key("Viewpoint")), OnlineSymbol("seilbahn", key("Cable car or lift"))),
        key("Water and shelter") to listOf(OnlineSymbol("quelle", key("Spring")), OnlineSymbol("unterstand", key("Shelter")), OnlineSymbol("huette", key("Hut without staff")), OnlineSymbol("huette_bewirtschaftet", key("Staffed mountain hut")), OnlineSymbol("camping", key("Campsite")), OnlineSymbol("badestelle", key("Place to swim"))),
        key("Masts, towers and power") to listOf(OnlineSymbol("stromleitung", key("Power line, a thin black line with small marks")), OnlineSymbol("mobilfunkmast", key("Phone mast")), OnlineSymbol("sendeturm", key("Radio or TV tower")), OnlineSymbol("turm", key("Tower")), OnlineSymbol("aussichtsturm", key("Lookout tower")), OnlineSymbol("wasserturm", key("Water tower")),
            OnlineSymbol("leuchtturm", key("Lighthouse")), OnlineSymbol("schornstein", key("Chimney")), OnlineSymbol("windkraftanlage", key("Wind turbine")), OnlineSymbol("kraftwerk", key("Power plant")), OnlineSymbol("photovoltaikanlage", key("Solar plant"))),
        key("Buildings and history") to listOf(OnlineSymbol("kirche", key("Church")), OnlineSymbol("kapelle", key("Chapel")), OnlineSymbol("wegkreuz", key("Wayside cross")), OnlineSymbol("kreuz", key("Large cross")), OnlineSymbol("burg", key("Castle")), OnlineSymbol("burgruine", key("Castle ruin")), OnlineSymbol("schloss", key("Palace")), OnlineSymbol("schlossruine", key("Palace ruin")),
            OnlineSymbol("denkmal", key("Monument")), OnlineSymbol("huegelgrab", key("Burial mound")), OnlineSymbol("muehle", key("Mill")), OnlineSymbol("stadion", key("Stadium"))),
        key("Landscape") to listOf(OnlineSymbol("hoehle", key("Cave")), OnlineSymbol("doline", key("Sinkhole")), OnlineSymbol("boeschung", key("Steep bank, the teeth point down")), OnlineSymbol("laubbaum", key("Single tree")), OnlineSymbol("bergwerk", key("Mine")), OnlineSymbol("bergwerk_stillgelegt", key("Old mine"))),
    )
}
