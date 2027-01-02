package app.trailkeeper

import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.trailkeeper.core.Format
import app.trailkeeper.core.GpxException
import app.trailkeeper.core.PlaceKind
import app.trailkeeper.data.Job
import app.trailkeeper.data.Maps
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Slopes
import app.trailkeeper.data.Store
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import app.trailkeeper.track.TrekService
import app.trailkeeper.ui.*
import app.trailkeeper.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var watcher: ScreenWatcher
    private val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private var tab by mutableStateOf(Tab.MAP)
    private val over = mutableStateListOf<Over>()
    private var swallow = false
    private val surface = lazy(LazyThreadSafetyMode.NONE) { MapSurface(this) }
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == false && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION))
            messages.tryEmit(tr("Allow precise location for Trailkeeper in Android settings"))
        watcher.optionsChanged()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        watcher = ScreenWatcher(this); Outdoors.load()
        if (b == null) handle(intent)
        if (!LocationEngine.allowed() && Prefs.options.value.experience != null) requestPermissions()
        setContent { AppTheme { Root() } }
    }
    private fun requestPermissions() = ask.launch(buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray())

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }
    override fun onStart() {
        super.onStart(); watcher.start(); OnlineMap.start(); Relief.start(); Session.appVisible(true)
        // Carry on with a trek that was running when the app was last closed or killed.
        LocationEngine.handler.post { if (Session.state.value.active) runCatching { ContextCompat.startForegroundService(this, Intent(this, TrekService::class.java)) } }
    }
    override fun onStop() { watcher.stop(); OnlineMap.stop(); Relief.stop(); Slopes.stop(); Session.appVisible(false); if (surface.isInitialized()) surface.value.save(); super.onStop() }
    override fun onDestroy() { if (surface.isInitialized()) surface.value.destroy(); super.onDestroy() }

    /** The touch that wakes the screen only wakes it. It never presses a button underneath. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { swallow = !watcher.looking.value; watcher.touched() }
        else if (!swallow) watcher.touched() // Dragging the map counts as use too.
        return if (swallow) true else super.dispatchTouchEvent(e)
    }

    @Suppress("DEPRECATION")
    private fun handle(i: Intent?) {
        val uri = when (i?.action) { Intent.ACTION_VIEW -> i.data; Intent.ACTION_SEND -> i.getParcelableExtra(Intent.EXTRA_STREAM); else -> null }
        if (uri != null) import(uri)
    }
    private fun import(uri: Uri) = lifecycleScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { Store.importGpx(uri) } }
        show(Tab.ROUTES); r.getOrNull()?.let { over.add(Over.Route(it.id)) }
        messages.emit(r.fold({ tr("Saved {0}, {1}", it.name, Format.distance(it.lengthM)) }, { if (it is GpxException) it.message!! else tr("Could not open that file.") }))
    }
    private fun show(t: Tab) { over.clear(); tab = t }
    private val go = Go(::show, { if (over.lastOrNull() != it) over.add(it) }, { over.removeLastOrNull() }, { messages.tryEmit(it) }, ::requestPermissions)

    @Composable
    private fun Root() {
        val looking by watcher.looking.collectAsStateWithLifecycle(); val snack = remember { SnackbarHostState() }
        val o by Prefs.options.collectAsStateWithLifecycle(); val plan by Planner.state.collectAsStateWithLifecycle(); val top = over.lastOrNull(); val welcome = o.experience == null
        LaunchedEffect(Unit) { launch { messages.collect { snack.showSnackbar(it) } }; Maps.done.collect { snack.showSnackbar(tr("{0} is ready to use offline", it)) } }
        // A finished download is installed on whatever page you are. Nothing runs when nothing is downloading.
        WhileVisible { withContext(Dispatchers.IO) { Maps.poll(); Maps.jobs.map { j -> j.values.any { it !is Job.Failed } }.distinctUntilChanged().collectLatest { while (it) { Maps.poll(); delay(1000) } } } }
        val onMap = tab == Tab.MAP && top == null && !welcome
        LaunchedEffect(onMap, tab, top, welcome, plan.active) {
            val sos = tab == Tab.SOS && top == null
            watcher.screen(onMap && !plan.active, sos, !welcome && (onMap || sos || (tab == Tab.PREPARE && top == null) || top == Over.Weather), onMap)
        }
        BackHandler(!welcome && (top != null || tab != Tab.MAP)) { if (over.removeLastOrNull() == null) tab = Tab.MAP }
        // While you draw on the map, all of the screen is for that.
        val drawing = onMap && plan.active
        // Everything is made again in the new language.
        key(o.lang) { CompositionLocalProvider(LocalGo provides go) { BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
            // On a phone held sideways, a bar at the bottom would take a quarter of the map.
            val side = maxWidth > maxHeight && maxHeight < 500.dp
            if (welcome) WelcomeScreen { Prefs.choose(it); if (!LocationEngine.allowed()) requestPermissions() }
            else Row {
                if (side && !drawing) NavigationRail(containerColor = Ink, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                    Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.Center) {
                        Tab.entries.forEach { t -> NavigationRailItem(tab == t, { show(t) }, { Icon(t.icon, null) }, label = { Text(t.label, maxLines = 1) },
                            colors = NavigationRailItemDefaults.colors(selectedIconColor = accent(t), unselectedIconColor = plain(t), unselectedTextColor = plain(t), selectedTextColor = plain(t), indicatorColor = Line)) }
                    }
                }
                Scaffold(Modifier.weight(1f), containerColor = Ink, snackbarHost = { SnackbarHost(snack) }, contentWindowInsets = WindowInsets(0), bottomBar = {
                    if (!side && !drawing) NavigationBar(containerColor = Ink) {
                        Tab.entries.forEach { t -> NavigationBarItem(tab == t, { show(t) }, { Icon(t.icon, null) }, label = { Text(t.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible, fontSize = if (Tab.entries.any { it.label.length > 9 }) 11.sp else 12.sp, letterSpacing = 0.sp) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = accent(t), unselectedIconColor = plain(t), unselectedTextColor = plain(t), selectedTextColor = plain(t), indicatorColor = Line)) }
                    }
                }) { pad -> Box(Modifier.padding(pad)) { when (top) {
                    Over.Settings -> SettingsScreen(watcher)
                    Over.Weather -> WeatherScreen()
                    Over.Maps -> MapsScreen()
                    Over.Find -> FindScreen(remember { surface.value.center() }, LocationEngine.fix.collectAsStateWithLifecycle().value) { p ->
                        val s = surface.value; show(Tab.MAP); s.goTo(p.point, if (p.kind == PlaceKind.TOWN) 14 else 15)
                        if (plan.active) Planner.add(p.point) else { Session.look(null); s.shown = Shown(p.name, p.point, app.trailkeeper.data.Search.about(p), listOf(Format.decimal(p.point.lat, p.point.lon))) }
                    }
                    Over.Keep -> KeepScreen()
                    is Over.Route -> RouteScreen(top.id)
                    is Over.Trek -> TrekScreen(top.id)
                    Over.Packing -> PackingScreen()
                    Over.Symbols -> SymbolsScreen()
                    is Over.Laws -> LawsScreen(top.first)
                    is Over.Read -> Outdoors.guide.article(top.article)?.let { ArticleScreen(it) }
                    null -> when (tab) {
                        Tab.MAP -> MapScreen(surface.value, watcher)
                        Tab.ROUTES -> RoutesScreen(::import)
                        Tab.PREPARE -> PrepareScreen()
                        Tab.GUIDE -> GuideScreen()
                        Tab.SOS -> SosScreen(watcher)
                    }
                } } }
            }
            if (!looking) Box(Modifier.fillMaxSize().background(Color.Black))
        } } }
    }
    private fun accent(t: Tab) = if (t == Tab.SOS) Danger else Trail
    private fun plain(t: Tab) = if (t == Tab.SOS) Danger else Paper
}
