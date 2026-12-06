package app.convoy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Find a place to share with the group, as a full page over the map. */
@Composable
fun SearchScreen(
    near: Fix?,
    search: suspend (String) -> List<Place>,
    onPick: (Place) -> Unit,
    onBack: () -> Unit,
    initialQuery: String = "",
    initialResults: List<Place> = emptyList(),
    autoFocus: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf(initialResults) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme

    BackHandler(onBack = onBack)
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }

    fun runSearch() {
        if (query.isBlank() || busy) return
        busy = true
        message = null
        scope.launch {
            try {
                results = search(query.trim())
                if (results.isEmpty()) message = "Nothing found for \"${query.trim()}\"."
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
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
                    placeholder = { Text("Town, café, fuel station…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    trailingIcon = {
                        IconButton(onClick = ::runSearch, enabled = query.isNotBlank()) {
                            Icon(painterResource(Ic.search), "Search")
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
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            }
            if (results.isEmpty() && message == null && !busy) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(Ic.pin), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Tip: you can also long-press anywhere on the map to drop a pin.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(results) { p ->
                    ListItem(
                        onClick = { onPick(p) },
                        supportingContent = {
                            Text(
                                listOfNotNull(
                                    p.label.substringAfter(", ", "").ifBlank { null },
                                    Geo.describe(near, p.lat, p.lng),
                                ).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingContent = { Icon(painterResource(Ic.place), null, tint = colors.primary) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) { Text(p.label.substringBefore(","), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                }
            }
        }
    }
}
