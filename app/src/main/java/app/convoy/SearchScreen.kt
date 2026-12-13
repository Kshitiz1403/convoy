package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Wait this long after the last keystroke before searching, so typing doesn't send a request per letter. */
private const val TYPING_PAUSE_MS = 400L

/**
 * Find a place to share with the group, as a full page over the map. Results update as you type,
 * nearest to [near] first, from Google when available (see [SearchSession]).
 */
@Composable
fun SearchScreen(
    near: Fix?,
    session: SearchSession,
    onPick: (Place) -> Unit,
    onBack: () -> Unit,
    initialQuery: String = "",
    initialResults: List<Suggestion> = emptyList(),
    autoFocus: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf(initialResults) }
    // What [results] are for, so a query that's already answered isn't sent again.
    var answered by remember { mutableStateOf(if (initialResults.isNotEmpty()) initialQuery.trim() else "") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme

    // Places picked before: all of them before typing, then the ones whose name matches. Free and instant.
    var historyChanged by remember { mutableIntStateOf(0) }
    val recents = remember(query, historyChanged) {
        if (query.isBlank()) session.history.all() else session.history.matching(query)
    }
    // A result that's already in the recents above it is left out.
    val shownResults = results.filterNot { s -> recents.any { it.place.label.equals(s.label, ignoreCase = true) } }

    BackHandler(onBack = onBack)
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }

    // Search as you type. A new keystroke cancels the pending search and starts the pause again.
    LaunchedEffect(query) {
        val q = query.trim()
        // A pasted Google Maps link: the place it stands for, not a search for its letters.
        if (MapLinks.isLink(q)) {
            results = emptyList()
            answered = ""
            message = null
            busy = true
            val found = try { session.locate(q, near) } finally { busy = false }
            when (found) {
                is Located.Here -> onPick(found.place)
                is Located.Search -> query = found.query
                is Located.Problem -> message = found.message
            }
            return@LaunchedEffect
        }
        if (q.length < session.minQuery) {
            results = emptyList()
            answered = ""
            message = null
            busy = false
            return@LaunchedEffect
        }
        if (q == answered) return@LaunchedEffect
        delay(TYPING_PAUSE_MS)
        busy = true
        message = null
        try {
            results = session.suggest(q, near)
            answered = q
            if (results.isEmpty()) message = "Nothing found for \"$q\"."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Search failed: ${e.message}"
        } finally {
            busy = false
        }
    }

    fun picked(place: Place, fromGoogle: Boolean) {
        session.history.add(place, fromGoogle)
        onPick(place)
    }

    // Google suggestions only have coordinates once picked: one more (cheap) request.
    fun pick(s: Suggestion) {
        s.place?.let { picked(it, s.fromGoogle); return }
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val place = session.resolve(s)
                if (place != null) picked(place, s.fromGoogle) else message = "Couldn't find where \"${s.title}\" is. Try another result."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Couldn't get that place: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Surface(Modifier.fillMaxSize().testTag("search_page"), color = colors.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            PageHeader("", onBack = onBack) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Place or Google Maps link") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    leadingIcon = { Icon(painterResource(Ic.search), null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }, modifier = Modifier.testTag("search_clear")) {
                                Icon(painterResource(Ic.close), "Clear")
                            }
                        }
                    },
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus).testTag("search_input"),
                )
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            if (near == null) {
                Hint(Ic.myLocation, "Your location isn't known yet, so results aren't sorted by distance. Start a ride or open the map near you first.")
            }
            if (session.googleConfigured && results.isNotEmpty() && results.none { it.fromGoogle }) {
                Hint(Ic.map, "Google search isn't working right now, so these results are from OpenStreetMap.")
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            }
            if (results.isEmpty() && recents.isEmpty() && message == null && !busy && near != null) {
                Hint(Ic.pin, "Places near you come first. You can also long-press anywhere on the map to drop a pin.")
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (recents.isNotEmpty()) {
                    item {
                        Text(
                            "Recent",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                }
                itemsIndexed(recents, key = { _, r -> "recent ${r.place.label} ${r.place.lat},${r.place.lng}" }) { i, r ->
                    ListItem(
                        onClick = {
                            session.history.pickedAgain(r)
                            onPick(r.place)
                        },
                        supportingContent = {
                            val distance = near?.let { Geo.shortDistance(Geo.distanceM(it.lat, it.lng, r.place.lat, r.place.lng)) }
                            Text(
                                listOfNotNull(r.subtitle.ifBlank { null }, distance).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingContent = { Icon(painterResource(Ic.history), null, tint = colors.onSurfaceVariant) },
                        trailingContent = {
                            IconButton(
                                onClick = {
                                    session.history.forget(r)
                                    historyChanged++
                                },
                                modifier = Modifier.testTag("forget_$i"),
                            ) { Icon(painterResource(Ic.close), "Remove from recent", tint = colors.onSurfaceVariant) }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.testTag("recent_$i"),
                    ) { Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                }
                items(shownResults, key = { it.id }) { s ->
                    ListItem(
                        onClick = { pick(s) },
                        supportingContent = {
                            Text(
                                listOfNotNull(s.subtitle.ifBlank { null }, s.distanceM?.let(Geo::shortDistance)).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingContent = { Icon(painterResource(Ic.place), null, tint = colors.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.testTag("result_${s.id}"),
                    ) { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                }
                if (shownResults.isNotEmpty() || recents.isNotEmpty()) {
                    item {
                        Attribution(
                            google = shownResults.any { it.fromGoogle } || recents.any { it.fromGoogle },
                            osm = shownResults.any { !it.fromGoogle } || recents.any { !it.fromGoogle },
                        )
                    }
                }
            }
        }
    }
}

/** Both services require credit where their results are shown (recents included). */
@Composable
private fun Attribution(google: Boolean, osm: Boolean) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (google) {
            Image(
                painterResource(
                    if (LocalDarkTheme.current) com.google.android.libraries.places.R.drawable.googlemaps_logo_withdarkoutline
                    else com.google.android.libraries.places.R.drawable.google_maps_attribution_image
                ),
                contentDescription = "Results from Google Maps",
                modifier = Modifier.testTag("google_attribution"),
            )
        }
        if (osm) {
            Text(
                "Results © OpenStreetMap contributors",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Hint(icon: Int, text: String) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
