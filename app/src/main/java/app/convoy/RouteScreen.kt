package app.convoy

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date

/** A place on my way, as the panel and the route page show it. */
internal class PlaceLine(
    val place: RoutePlace,
    /** When I get there; null with arrival times off, or without my position. */
    val arrival: ArrivalRow.State?,
    /** "waiting for Ravi", while I'm there. */
    val company: String?,
    /** "Stop · 1.2 km ahead · by Ravi" */
    val about: String,
    val here: Boolean,
    /** Behind me. [left]: when I set off from there, unless I skipped it. */
    val done: Boolean,
    val left: Long?,
)

internal fun placeLine(p: RoutePlace, route: Route, state: RideUiState, arrivalTimes: Boolean): PlaceLine {
    val id = state.myId ?: "me"
    val me = state.me
    val here = p.isHere(id)
    return PlaceLine(
        place = p,
        arrival = if (!arrivalTimes || me == null) null else EtaText.stateOf(id, me.spot(), p, route, state.times, state.now),
        company = if (here && state.rideActive && state.connected) StopText.company(p, state.riders, state.myId, state.now) else null,
        about = listOfNotNull(
            if (p.kind == PlaceKind.STOP) "Stop ${p.number}" else p.kind.label,
            Geo.describe(me, p.place.lat, p.place.lng), p.place.byName?.let { "by $it" },
        ).joinToString(" · "),
        here = here,
        done = !here && !p.aheadOf(id),
        left = p.visits[id]?.takeIf { it.at != null }?.left,
    )
}

/**
 * Where to, above the ride buttons: never more than two places. On the way that's the next one, with Go, and the
 * last. At a stop it's where you are, and the next one, with Go for when you set off.
 */
@Composable
internal fun PlacesSection(
    route: Route,
    myId: String,
    line: (RoutePlace) -> PlaceLine,
    onOpen: (RoutePlace) -> Unit,
    onNavigate: (Place) -> Unit,
    onRoute: () -> Unit,
    onSetDestination: () -> Unit,
) {
    val at = route.at(myId)
    val ahead = route.ahead(myId)
    if (at == null && ahead.isEmpty()) {
        SetDestination(onSetDestination)
        return
    }
    val stopsLeft = ahead.any { it.kind == PlaceKind.STOP }
    val go: @Composable (RoutePlace) -> Unit = { GoButton("go_${tag(it)}") { onNavigate(it.place) } }
    val all: @Composable () -> Unit = { RouteButton(onRoute) }
    if (at != null) {
        PlaceRow(line(at), onOpen) { if (stopsLeft && ahead.size > 1) all() }
        ahead.firstOrNull()?.let { PlaceRow(line(it), onOpen) { go(it) } }
    } else {
        PlaceRow(line(ahead.first()), onOpen) { go(ahead.first()) }
        if (ahead.size > 1) PlaceRow(line(ahead.last()), onOpen) { if (stopsLeft) all() else go(ahead.last()) }
    }
}

private fun tag(p: RoutePlace) = if (p.kind == PlaceKind.STOP) "stop${p.number}" else p.kind.key

@Composable
private fun SetDestination(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick)
            .testTag("set_destination").padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(Ic.flag), null, tint = colors.onSecondaryContainer, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Set a destination", style = MaterialTheme.typography.titleMedium)
            Text("Search, or long-press the map", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Icon(painterResource(Ic.search), null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun GoButton(tag: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.testTag(tag)) {
        Icon(painterResource(Ic.navigate), null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Go")
    }
}

@Composable
private fun RouteButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.testTag("route")) {
        Icon(painterResource(Ic.route), null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Route")
    }
}

/** The place's marker, as on the map: the stop's number, or its icon. A tick once you're there. */
@Composable
internal fun PlaceBadge(p: RoutePlace, here: Boolean, done: Boolean, size: Dp = 40.dp) {
    val signals = LocalSignals.current
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when {
        here -> signals.go to signals.onGo
        done -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        p.kind == PlaceKind.REGROUP -> signals.regroup to signals.onRegroup
        else -> colors.inverseSurface to colors.inverseOnSurface
    }
    @DrawableRes val icon = when {
        here || done -> Ic.check
        p.kind == PlaceKind.REGROUP -> Ic.regroup
        p.kind == PlaceKind.DEST -> Ic.flag
        else -> null
    }
    Box(Modifier.size(size).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        if (icon != null) Icon(painterResource(icon), null, tint = fg, modifier = Modifier.size(size * 0.55f))
        else Text(
            "${p.number}", color = fg, fontWeight = FontWeight.Bold,
            style = if (size > 40.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun PlaceRow(l: PlaceLine, onOpen: (RoutePlace) -> Unit, button: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { onOpen(l.place) }.heightIn(min = 52.dp).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceBadge(l.place, l.here, l.done)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(l.place.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PlaceStatus(l)
        }
        Spacer(Modifier.width(8.dp))
        button()
    }
}

/** One line, the same height whatever it says, so the buttons below don't move when a time arrives. */
@Composable
private fun PlaceStatus(l: PlaceLine) {
    val a = l.arrival
    val bold = l.here || a is ArrivalRow.State.OnTheWay
    val text = when {
        l.here -> listOfNotNull("You're here", l.company).joinToString(" · ")
        l.done -> l.left?.let { "Left ${clock(it)}" } ?: "Skipped"
        a is ArrivalRow.State.OnTheWay -> "${EtaText.duration(a.seconds, a.rough)} · ${clock(a)} · ${EtaText.distance(a.meters)}"
        a == ArrivalRow.State.There -> "${l.about.substringBefore(" · ")} · you're there"
        else -> l.about
    }
    Text(
        text,
        style = (if (bold) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall).copy(lineHeight = MaterialTheme.typography.bodyMedium.lineHeight),
        fontWeight = if (bold) FontWeight.Bold else null,
        color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (a is ArrivalRow.State.OnTheWay) Modifier.testTag("eta_${tag(l.place)}") else Modifier,
    )
}

/** A time as the phone writes times: "9:46 PM" or "21:46". */
@Composable
internal fun clock(at: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(at))

/** An arrival time; a rough one to the nearest 5 minutes. */
@Composable
internal fun clock(s: ArrivalRow.State.OnTheWay): String = clock(EtaText.arrival(s.at, s.rough))

/** Where the times come from, and what they leave out. */
@Composable
internal fun TimesNote(rough: Boolean, modifier: Modifier = Modifier) {
    Text(
        if (rough) "“About” is a rough time, without traffic. Time at stops isn't counted. Data © OpenStreetMap contributors."
        else "Times from Google Maps, with traffic. Time at stops isn't counted.",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** All the group's places in riding order, as a full page over the map: to add stops and change their order. */
@Composable
internal fun RoutePage(
    route: Route,
    line: (RoutePlace) -> PlaceLine,
    onOpen: (RoutePlace) -> Unit,
    onOrder: (List<String>) -> Unit,
    onAddStop: () -> Unit,
    onSetDestination: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onBack)
    val lines = route.places.map(line)
    Surface(Modifier.fillMaxSize().testTag("route_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            PageHeader("Route", onBack)
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(lines, key = { _, l -> l.place.id }) { i, l ->
                    RouteRow(
                        l, first = i == 0, last = i == lines.lastIndex, onOpen = { onOpen(l.place) },
                        earlier = swapped(route, l.place, -1)?.let { ids -> { onOrder(ids) } },
                        later = swapped(route, l.place, 1)?.let { ids -> { onOrder(ids) } },
                    )
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (route.places.none { it.kind == PlaceKind.DEST }) SetDestination(onSetDestination)
                        val times = lines.mapNotNull { it.arrival as? ArrivalRow.State.OnTheWay }
                        if (times.isNotEmpty()) TimesNote(times.any { it.rough })
                    }
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (route.full) Text("${Route.MOST_STOPS} stops is the most.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Button(onClick = onAddStop, enabled = !route.full, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("add_stop")) {
                    Icon(painterResource(Ic.add), null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a stop", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** The stops' ids with this one moved up or down one place; null if it can't be. Stops somebody has been to stay put. */
private fun swapped(route: Route, p: RoutePlace, by: Int): List<String>? {
    if (p.kind != PlaceKind.STOP) return null
    val stops = route.stops
    val from = stops.indexOfFirst { it.id == p.id }
    val other = stops.getOrNull(from + by) ?: return null
    if (p.visits.isNotEmpty() || other.visits.isNotEmpty()) return null
    return stops.map { it.id }.toMutableList().apply { add(from + by, removeAt(from)) }
}

@Composable
private fun RouteRow(l: PlaceLine, first: Boolean, last: Boolean, onOpen: () -> Unit, earlier: (() -> Unit)?, later: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("route_${tag(l.place)}")
            // The road between the badges.
            .drawBehind {
                val x = 36.dp.toPx()
                drawLine(
                    colors.outlineVariant, Offset(x, if (first) size.height / 2 else 0f), Offset(x, if (last) size.height / 2 else size.height),
                    strokeWidth = 3.dp.toPx(),
                )
            }
            .heightIn(min = 72.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceBadge(l.place, l.here, l.done)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).alpha(if (l.done) 0.6f else 1f)) {
            Text(l.place.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            PlaceStatus(l)
        }
        if (earlier != null || later != null) {
            IconButton(onClick = { earlier?.invoke() }, enabled = earlier != null, modifier = Modifier.size(52.dp).testTag("earlier_${l.place.number}")) {
                Icon(painterResource(Ic.up), "Move ${l.place.label} earlier", modifier = Modifier.size(28.dp))
            }
            IconButton(onClick = { later?.invoke() }, enabled = later != null, modifier = Modifier.size(52.dp).testTag("later_${l.place.number}")) {
                Icon(painterResource(Ic.down), "Move ${l.place.label} later", modifier = Modifier.size(28.dp))
            }
        }
    }
}
