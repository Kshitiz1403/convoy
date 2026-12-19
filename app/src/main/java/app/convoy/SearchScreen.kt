package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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
            val found = try { session.locate(q) } finally { busy = false }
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

    val ink = ink()
    InkPage("search_page") {
        val sizes = LocalInkSizes.current
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = sizes.side)) {
                InkBack(onBack) {
                    if (query.isNotEmpty()) Box(
                        Modifier.offset(x = 18.dp).size(64.dp).clip(CircleShape).clickable(role = Role.Button) { query = "" }.testTag("search_clear"), contentAlignment = Alignment.Center,
                    ) { Icon(painterResource(Ic.close), "Clear", tint = ink.ink, modifier = Modifier.size(28.dp)) }
                }
                val big = InkText.word.copy(fontSize = if (sizes.small) 36.sp else 44.sp, lineHeight = if (sizes.small) 46.sp else 56.sp, letterSpacing = (-0.05).em, color = ink.ink)
                BasicTextField(
                    query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus).testTag("search_input").semantics { contentDescription = "Place or Google Maps link" },
                    textStyle = big, singleLine = true, cursorBrush = SolidColor(ink.ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    decorationBox = { field ->
                        Box {
                            if (query.isEmpty()) Text("Place or map link", style = big.copy(color = ink.muted), maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
                            field()
                        }
                    },
                )
                Box(Modifier.fillMaxWidth().height(12.dp), contentAlignment = Alignment.Center) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ink.ink, trackColor = ink.tint)
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = sizes.side, end = sizes.side, bottom = 24.dp)) {
                if (near == null) item { InkNote("Your location isn't known yet, so results aren't sorted by distance.", Modifier.padding(vertical = 10.dp)) }
                if (session.googleConfigured && results.isNotEmpty() && results.none { it.fromGoogle }) item {
                    InkNote("Google search isn't working right now, so these results are from OpenStreetMap.", Modifier.padding(vertical = 10.dp))
                }
                message?.let { item { InkNote(it, Modifier.padding(vertical = 10.dp)) } }
                if (results.isEmpty() && recents.isEmpty() && message == null && !busy && near != null) item {
                    InkNote("Places near you come first. You can also hold the map anywhere to pick a spot.", Modifier.padding(vertical = 10.dp))
                }
                if (recents.isNotEmpty()) item { InkNote("Recent", Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                itemsIndexed(recents, key = { _, r -> "recent ${r.place.label} ${r.place.lat},${r.place.lng}" }) { i, r ->
                    val distance = near?.let { Geo.shortDistance(Geo.distanceM(it.lat, it.lng, r.place.lat, r.place.lng)) }
                    Found(r.title, listOfNotNull(r.subtitle.ifBlank { null }, distance).joinToString(", "), "recent_$i", onClick = {
                        session.history.pickedAgain(r)
                        onPick(r.place)
                    }) {
                        Box(
                            Modifier.offset(x = 16.dp).size(56.dp).clip(CircleShape).clickable(role = Role.Button) {
                                session.history.forget(r)
                                historyChanged++
                            }.testTag("forget_$i"),
                            contentAlignment = Alignment.Center,
                        ) { Icon(painterResource(Ic.close), "Remove from recent", tint = ink.ink, modifier = Modifier.size(24.dp)) }
                    }
                }
                items(shownResults, key = { it.id }) { s ->
                    Found(s.title, s.subtitle, "result_${s.id}", onClick = { pick(s) }) {
                        s.distanceM?.let { Text(Geo.shortDistance(it), style = InkText.item.copy(fontWeight = FontWeight(450)), color = ink.ink, maxLines = 1) }
                    }
                }
                if (shownResults.isNotEmpty() || recents.isNotEmpty()) item {
                    Attribution(
                        google = shownResults.any { it.fromGoogle } || recents.any { it.fromGoogle },
                        osm = shownResults.any { !it.fromGoogle } || recents.any { !it.fromGoogle },
                    )
                }
            }
        }
    }
}

/** A place to pick. */
@Composable
private fun Found(title: String, about: String, tag: String, onClick: () -> Unit, end: @Composable () -> Unit) {
    val ink = ink()
    Row(
        Modifier.fillMaxWidth().line(Modifier.clickable(onClick = onClick).testTag(tag)).heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = InkText.item, color = ink.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (about.isNotBlank()) Text(about, style = InkText.plain, color = ink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

/** Both services require credit where their results are shown (recents included). */
@Composable
private fun Attribution(google: Boolean, osm: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        if (osm) InkNote("Results © OpenStreetMap contributors")
    }
}
