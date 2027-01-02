package app.trailkeeper.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.CampLaw
import app.trailkeeper.core.key
import app.trailkeeper.data.MapStyle
import app.trailkeeper.data.Prefs
import app.trailkeeper.core.tr

// Always dark: on an OLED screen dark pixels use less power, and it is easier on the eyes at night.
val Ink = Color(0xFF0E1512); val Panel = Color(0xFF18221E); val Line = Color(0xFF2B3A33)
val Paper = Color(0xFFF1EDE2); val Muted = Color(0xFFA9B8B0); val Trail = Color(0xFFF59A3C)
val Good = Color(0xFF7FD1A0); val Warn = Color(0xFFFFC857); val Danger = Color(0xFFE5484D); val Plum = Color(0xFF8E24AA)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Trail, onPrimary = Ink, background = Ink, onBackground = Paper, surface = Ink, onSurface = Paper,
        surfaceVariant = Panel, onSurfaceVariant = Muted, surfaceContainer = Panel, surfaceContainerHigh = Panel,
        surfaceContainerHighest = Line, secondaryContainer = Line, onSecondaryContainer = Paper, outline = Color(0xFF7D9187), error = Danger,
    ), content = content,
)

/** Repeats work only while the app is on screen, so nothing ticks in the background. */
@Composable
fun WhileVisible(vararg keys: Any?, block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, *keys) { life.repeatOnLifecycle(Lifecycle.State.STARTED, block) }
}

/** The five places in the bar: before you go, on the way, afterwards, learning, and trouble. */
enum class Tab(private val text: String, val icon: ImageVector) {
    MAP(key("Map"), Icons.Rounded.Map), ROUTES(key("Routes"), Icons.Rounded.Route), PREPARE(key("Prepare"), Icons.Rounded.Checklist),
    GUIDE(key("Guide"), Icons.AutoMirrored.Rounded.MenuBook), SOS("SOS", Icons.Rounded.Emergency);
    val label get() = tr(text)
}
/** Pages that open on top of a tab. Back closes them one by one. */
sealed interface Over {
    data object Settings : Over; data object Weather : Over; data object Maps : Over; data object Packing : Over; data object Symbols : Over
    /** Search by name. */ data object Find : Over; /** Back-ups. */ data object Keep : Over; data class Route(val id: String) : Over; data class Trek(val id: String) : Over
    data class Laws(val first: List<CampLaw>) : Over; data class Read(val article: String) : Over
}
/** Everything a page can ask of the app around it. */
class Go(val to: (Tab) -> Unit, val open: (Over) -> Unit, val back: () -> Unit, val say: (String) -> Unit, val permission: () -> Unit)
val LocalGo = staticCompositionLocalOf<Go> { error("no app") }
/** True when text no longer fits side by side, because of large letters or a narrow phone. */
@Composable fun roomy() = LocalDensity.current.fontScale <= 1.15f && LocalConfiguration.current.screenWidthDp >= 360

@Composable
fun Page(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, bare: Boolean = false, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxSize(), color = Ink, contentColor = Paper) { Column(Modifier.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxSize().statusBarsPadding().displayCutoutPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("Back")) }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            action?.invoke()
            if (onBack == null && !bare) { val go = LocalGo.current; IconButton({ go.open(Over.Settings) }) { Icon(Icons.Rounded.Settings, tr("Settings"), tint = Muted) } }
        }
        if (subtitle != null) Text(subtitle, color = Muted, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(16.dp)); content()
    } }

@Composable
fun Card2(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp), content = content) }

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) = Column(modifier.padding(end = 6.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.Start) {
    // Shrinks to fit instead of cutting a number in half.
    Text(value, autoSize = TextAutoSize.StepBased(12.sp, 22.sp, 1.sp), fontWeight = FontWeight.SemiBold, maxLines = 1)
    Text(label, autoSize = TextAutoSize.StepBased(8.sp, 12.sp, 0.5.sp), color = Muted, maxLines = 1)
}

@Composable fun Head(t: String) = Text(t, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
@Composable fun Title(t: String, m: Modifier = Modifier) = Text(t, m, fontWeight = FontWeight.SemiBold)
/** The whole row switches, so it is easy to hit and screen readers say it as one thing. */
@Composable
fun Toggle(title: String, detail: String?, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, fontWeight = FontWeight.SemiBold); if (detail != null) Text(detail, color = Muted) }; Switch(on, null)
}
@Composable
fun <T> Choices(all: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) = FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { all.forEach { FilterChip(it == now, { set(it) }, { Text(label(it)) }) } }
@Composable
fun Legend(style: MapStyle = Prefs.options.collectAsStateWithLifecycle().value.style) = Column {
    (if (style == MapStyle.LANDMARKS) listOf(Color(0xFF4CAF61) to tr("Green band: marked hiking route, such as a GR trail"), Trail to tr("Orange dashes: easy hiking, T1"), Color(0xFF6F8BFF) to tr("Blue dashes: mountain hiking, T2"), Danger to tr("Red dashes: demanding, T3. Needs a sure foot."), Color(0xFFE0449F) to tr("Pink dots: alpine, T4 to T6, and via ferratas. Climbing skills needed."), Color(0xFFB9C2BD) to tr("Black dashes: no difficulty known. Long ones are tracks, short ones paths."))
    else listOf(Color(0xFF4CAF61) to tr("Green: marked hiking route, such as a GR trail. The same at every zoom level."), Trail to tr("Orange: easy hiking, T1"), Color(0xFF6F8BFF) to tr("Blue: mountain hiking, T2"), Danger to tr("Red: demanding, T3. Needs a sure foot."), Paper to tr("Black, or white on a dark map: alpine, T4 to T6. Climbing skills needed."), Color(0xFFB98A4A) to tr("Brown or grey: no difficulty known"))).forEach { (c, t) ->
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { Surface(Modifier.size(28.dp, 5.dp), color = c, shape = MaterialTheme.shapes.small) {}; Spacer(Modifier.width(12.dp)); Text(t) }
    }
}

/** The words on a button. They take a second line before anything is cut off, as some languages need more room. */
@Composable
fun ButtonText(text: String) = androidx.compose.material3.Text(text, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp))
