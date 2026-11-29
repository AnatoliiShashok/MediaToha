package com.mediatoha.app

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlin.math.roundToInt

private val NeonCyan = Color(0xFF00F3FF)

/** Accent colour of the current theme. */
private val Cyan: Color
    @Composable get() = MaterialTheme.colorScheme.primary

@Composable
fun MediaTohaTheme(theme: String = "neon", content: @Composable () -> Unit) {
    val scheme = when (theme) {
        "light" -> lightColorScheme(
            primary = Color(0xFF0891B2), onPrimary = Color.White, secondary = Color(0xFF7C3AED),
            secondaryContainer = Color(0xFFCFFAFE), onSecondaryContainer = Color(0xFF164E63),
            background = Color(0xFFF1F5F9), onBackground = Color(0xFF0F172A),
            surface = Color.White, onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFE2E8F0), onSurfaceVariant = Color(0xFF475569),
            surfaceContainerLow = Color(0xFFF8FAFC), surfaceContainer = Color(0xFFEEF2F7),
            surfaceContainerHigh = Color(0xFFE8EDF3), surfaceContainerHighest = Color(0xFFE2E8F0),
            outline = Color(0xFF94A3B8), outlineVariant = Color(0xFFCBD5E1)
        )
        "dark" -> darkColorScheme(
            primary = Color(0xFF82B1FF), onPrimary = Color(0xFF0A1A33), secondary = Color(0xFFB39DDB),
            secondaryContainer = Color(0xFF2D3F5C), onSecondaryContainer = Color(0xFFD6E3FF),
            background = Color(0xFF121212), onBackground = Color(0xFFE6E6E6),
            surface = Color(0xFF1E1E1E), onSurface = Color(0xFFE6E6E6),
            surfaceVariant = Color(0xFF2A2A2A), onSurfaceVariant = Color(0xFFB0B0B0),
            surfaceContainerLow = Color(0xFF1A1A1A), surfaceContainer = Color(0xFF1E1E1E),
            surfaceContainerHigh = Color(0xFF262626), surfaceContainerHighest = Color(0xFF2C2C2C),
            outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFF3A3A3A)
        )
        else -> darkColorScheme(
            primary = NeonCyan, onPrimary = Color(0xFF041015), secondary = Color(0xFF9D4EDD),
            background = Color(0xFF090D16), onBackground = Color(0xFFF1F5F9),
            surface = Color(0xFF121826), onSurface = Color(0xFFF1F5F9),
            surfaceVariant = Color(0xFF1A2233), onSurfaceVariant = Color(0xFFB4C0D0)
        )
    }
    // Dark status/navigation bar icons on the light theme, light icons on the dark themes.
    val lightBars = theme == "light"
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            val c = WindowCompat.getInsetsController(w, view)
            c.isAppearanceLightStatusBars = lightBars
            c.isAppearanceLightNavigationBars = lightBars
        }
    }
    MaterialTheme(
        colorScheme = scheme,
        content = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                content = content
            )
        }
    )
}

fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun AppRoot(vm: AppViewModel, onLang: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var full by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Notice.flow.collect { snack.showSnackbar(ctx.getString(it)) } }
    val nav = listOf(
        Icons.Default.Home to R.string.tab_home,
        Icons.Default.Search to R.string.tab_search,
        Icons.Default.Radio to R.string.tab_radio,
        Icons.Default.LibraryMusic to R.string.tab_library,
        Icons.Default.Settings to R.string.tab_settings
    )
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Column {
                    if (vm.current != null) MiniPlayer(vm) { full = true }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        nav.forEachIndexed { i, (icon, label) ->
                            NavigationBarItem(
                                selected = tab == i,
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Cyan, selectedTextColor = Cyan,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    indicatorColor = MaterialTheme.colorScheme.surfaceVariant
                                ),
                                onClick = { tab = i },
                                icon = { Icon(icon, contentDescription = null) },
                                label = { Text(stringResource(label), maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> HomeScreen(vm)
                    1 -> SearchScreen(vm)
                    2 -> RadioScreen(vm)
                    3 -> LibraryScreen(vm)
                    else -> SettingsScreen(vm, onLang)
                }
            }
        }
        AnimatedVisibility(full, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            FullPlayer(vm) { full = false }
        }
        vm.pickFor?.let { PlaylistPicker(vm, it) }
        vm.update?.let { u ->
            AlertDialog(
                onDismissRequest = { vm.dismissUpdate() },
                title = { Text(stringResource(R.string.update_available, u.version)) },
                text = {
                    Column {
                        if (u.notes.isNotBlank()) Text(u.notes.take(600), style = MaterialTheme.typography.bodySmall)
                        vm.updateProgress?.let { p ->
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { vm.installUpdate() }, enabled = vm.updateProgress == null) { Text(stringResource(R.string.update_now)) } },
                dismissButton = { TextButton(onClick = { vm.dismissUpdate() }) { Text(stringResource(R.string.update_later)) } }
            )
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 130.dp))
    }
}

// ---------------------------------------------------------------- shared pieces

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Note(text: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CoverCard(t: Track, playing: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        AsyncImage(
            model = t.cover,
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (playing) Modifier.border(3.dp, Cyan, RoundedCornerShape(14.dp)) else Modifier),
            contentScale = ContentScale.Crop
        )
        Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = if (playing) Cyan else Color.Unspecified, modifier = Modifier.padding(top = 6.dp))
        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TrackRow(vm: AppViewModel, t: Track, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val playing = vm.current?.mediaId == t.mediaId
    Row(
        Modifier.fillMaxWidth()
            .background(if (playing) Cyan.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = t.cover, contentDescription = null,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (playing) Modifier.border(2.dp, Cyan, RoundedCornerShape(8.dp)) else Modifier),
            contentScale = ContentScale.Crop
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, color = if (playing) Cyan else Color.Unspecified)
            Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (playing && vm.isPlaying) Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Cyan, modifier = Modifier.size(20.dp))
        IconButton(onClick = { vm.toggleFav(t) }) {
            val fav = t.id in vm.favIds
            Icon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = null, tint = if (fav) Color(0xFFFF3B6B) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = null) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.add_queue)) }, onClick = { vm.addToQueue(t); menu = false })
                DropdownMenuItem(text = { Text(stringResource(R.string.add_playlist)) }, onClick = { vm.pickFor = t; menu = false })
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, hint: String, onSearch: () -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = { if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, contentDescription = null) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        shape = RoundedCornerShape(28.dp)
    )
}

// ---------------------------------------------------------------- screens

@Composable
fun HomeScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.hits), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.loadHits() }) { Icon(Icons.Default.Refresh, contentDescription = null) }
            Button(onClick = { if (vm.hits.isNotEmpty()) vm.play(vm.hits, 0) }) { Text(stringResource(R.string.play_all)) }
        }
        when {
            vm.hitsLoading -> Loading()
            vm.hits.isEmpty() -> Note(stringResource(R.string.error_search))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                gridItemsIndexed(vm.hits) { i, t -> CoverCard(t, vm.current?.mediaId == t.mediaId) { vm.play(vm.hits, i) } }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    var text by rememberSaveable { mutableStateOf(vm.query) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        SearchField(text, { text = it }, stringResource(R.string.search_hint)) { vm.search(text) }
        when {
            vm.searching && vm.results.isEmpty() -> Loading()
            vm.searchError != null -> Note(stringResource(vm.searchError ?: R.string.error_search))
            vm.query.length >= 2 && vm.results.isEmpty() -> Note(stringResource(R.string.no_results))
            else -> LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(vm.results) { i, t -> TrackRow(vm, t) { vm.play(vm.results, i) } }
                if (vm.hasMore) item {
                    LaunchedEffect(vm.results.size) { vm.searchMore() }
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
        }
    }
}

@Composable
fun RadioScreen(vm: AppViewModel) {
    var q by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ua" to R.string.reg_ua, "es" to R.string.reg_es, "eu" to R.string.reg_eu).forEach { (code, label) ->
                FilterChip(selected = vm.region == code, onClick = { vm.loadRadio(code, q) }, label = { Text(stringResource(label)) })
            }
        }
        SearchField(q, { q = it }, stringResource(R.string.radio_search_hint)) { vm.loadRadio(vm.region, q) }
        when {
            vm.radioLoading -> Loading()
            vm.stations.isEmpty() -> Note(stringResource(R.string.no_results))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(120.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                gridItemsIndexed(vm.stations) { i, s -> CoverCard(s, vm.current?.mediaId == s.mediaId) { vm.play(vm.stations, i) } }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: Int, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = Cyan, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
fun LibraryScreen(vm: AppViewModel) {
    val favs by vm.favorites.collectAsState(initial = emptyList())
    val hist by vm.history.collectAsState(initial = emptyList())
    val pls by vm.playlists.collectAsState(initial = emptyList())
    var open by remember { mutableStateOf<Long?>(null) }
    var creating by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize()) {
        item { SectionHeader(R.string.playlists) { IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = null) } } }
        items(pls, key = { it.id }) { p -> PlaylistBlock(vm, p, open == p.id) { open = if (open == p.id) null else p.id } }
        item { SectionHeader(R.string.favorites) }
        if (favs.isEmpty()) item { Note(stringResource(R.string.empty)) }
        itemsIndexed(favs) { i, t -> TrackRow(vm, t) { vm.play(favs, i) } }
        item { SectionHeader(R.string.history) { if (hist.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Default.Delete, contentDescription = null) } } }
        if (hist.isEmpty()) item { Note(stringResource(R.string.empty)) }
        itemsIndexed(hist) { i, t -> TrackRow(vm, t) { vm.play(hist, i) } }
    }
    if (creating) NameDialog(onDismiss = { creating = false }) { vm.createPlaylist(it); creating = false }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.clear_history_q)) },
        confirmButton = { TextButton(onClick = { vm.clearHistory(); confirmClear = false }) { Text(stringResource(R.string.clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun PlaylistBlock(vm: AppViewModel, p: PlaylistE, open: Boolean, toggle: () -> Unit) {
    val flow = remember(p.id) { vm.playlistTracks(p.id) }
    val tracks by flow.collectAsState(initial = emptyList())
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(p.name + "  (" + tracks.size + ")", modifier = Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { if (tracks.isNotEmpty()) vm.play(tracks, 0, true) }) { Icon(Icons.Default.PlayArrow, contentDescription = null) }
            IconButton(onClick = { vm.deletePlaylist(p.id) }) { Icon(Icons.Default.Delete, contentDescription = null) }
        }
        if (open) tracks.forEachIndexed { i, t -> TrackRow(vm, t) { vm.play(tracks, i, true) } }
    }
}

@Composable
private fun NameDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_playlist)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.playlist_name)) }) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onOk(name) }) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun PlaylistPicker(vm: AppViewModel, t: Track) {
    val pls by vm.playlists.collectAsState(initial = emptyList())
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.pickFor = null },
        title = { Text(stringResource(R.string.add_playlist)) },
        text = {
            Column {
                pls.forEach { p ->
                    Text(p.name, modifier = Modifier.fillMaxWidth().clickable { vm.addToPlaylist(p.id, t); vm.pickFor = null }.padding(vertical = 12.dp))
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.new_playlist)) })
            }
        },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) { vm.createPlaylist(name, t); vm.pickFor = null } }) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton(onClick = { vm.pickFor = null }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun SettingsScreen(vm: AppViewModel, onLang: () -> Unit) {
    var lang by remember { mutableStateOf(Prefs.lang) }
    var keep by remember { mutableStateOf(Prefs.keepPlaying) }
    val exportL = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) vm.exportTo(uri) }
    val importL = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFrom(uri) }
    val presets = listOf(
        "Flat" to listOf(0, 0, 0, 0, 0), "Bass" to listOf(9, 6, 2, 0, -1), "Rock" to listOf(5, 3, -1, 3, 5),
        "Pop" to listOf(-1, 2, 4, 2, -1), "Electronic" to listOf(6, 4, 0, 2, 5)
    )
    val freqs = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.theme), style = MaterialTheme.typography.titleMedium, color = Cyan)
            listOf("neon" to R.string.theme_neon, "dark" to R.string.theme_dark, "light" to R.string.theme_light).forEach { (code, label) ->
                Row(Modifier.fillMaxWidth().clickable { vm.selectTheme(code) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = vm.theme == code, onClick = null)
                    Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                }
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium, color = Cyan)
            listOf("auto" to R.string.lang_auto, "uk" to R.string.lang_uk, "es" to R.string.lang_es).forEach { (code, label) ->
                Row(Modifier.fillMaxWidth().clickable { if (lang != code) { lang = code; vm.setLang(code); onLang() } }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = lang == code, onClick = null)
                    Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                }
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.equalizer), style = MaterialTheme.typography.titleMedium, color = Cyan)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.forEach { (n, l) -> AssistChip(onClick = { vm.setEqAll(l) }, label = { Text(n) }) }
            }
            freqs.forEachIndexed { i, f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f, modifier = Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall)
                    Slider(value = vm.eq[i].toFloat(), onValueChange = { vm.setEq(i, it.roundToInt()) }, valueRange = -12f..12f, modifier = Modifier.weight(1f))
                    Text("${vm.eq[i]} dB", modifier = Modifier.width(52.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.sleep_timer), style = MaterialTheme.typography.titleMedium, color = Cyan)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 15, 30, 60).forEach { m ->
                    FilterChip(selected = vm.sleepMin == m, onClick = { vm.setSleep(m) },
                        label = { Text(if (m == 0) stringResource(R.string.off) else stringResource(R.string.minutes, m)) })
                }
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.keep_playing), modifier = Modifier.weight(1f))
                Switch(checked = keep, onCheckedChange = { keep = it; Prefs.keepPlaying = it })
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.backup), style = MaterialTheme.typography.titleMedium, color = Cyan)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { exportL.launch("mediatoha-backup.json") }) { Text(stringResource(R.string.export_btn)) }
                OutlinedButton(onClick = { importL.launch(arrayOf("application/json", "*/*")) }) { Text(stringResource(R.string.import_btn)) }
            }
        } }
        Card { Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.about), style = MaterialTheme.typography.titleMedium, color = Cyan)
            Text("MediaToha", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            Text(stringResource(R.string.version) + ": " + Updater.currentVersion(LocalContext.current))
            Text(stringResource(R.string.author) + ": Anatolii Serediuk")
            OutlinedButton(onClick = { vm.checkUpdate(true) }, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.update_check)) }
        } }
    }
}

// ---------------------------------------------------------------- players

@Composable
fun MiniPlayer(vm: AppViewModel, open: () -> Unit) {
    val t = vm.current ?: return
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = open)) {
        LinearProgressIndicator(
            progress = { if (vm.duration > 0) (vm.position.toFloat() / vm.duration).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp)
        )
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = t.cover, contentDescription = null,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { vm.toggle() }) { Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null) }
            IconButton(onClick = { vm.next() }) { Icon(Icons.Default.SkipNext, contentDescription = null) }
            IconButton(onClick = { vm.stopPlayback() }) { Icon(Icons.Default.Close, contentDescription = null) }
        }
    }
}

@Composable
fun FullPlayer(vm: AppViewModel, close: () -> Unit) {
    BackHandler(onBack = close)
    val t = vm.current
    var showQueue by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = close) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) }
            Text(stringResource(R.string.now_playing), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { showQueue = !showQueue }) { Icon(Icons.Default.QueueMusic, contentDescription = null, tint = if (showQueue) Cyan else MaterialTheme.colorScheme.onSurface) }
        }
        if (showQueue) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(vm.queue) { i, q ->
                    Row(Modifier.fillMaxWidth().clickable { vm.playIndex(i) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = q.cover, contentDescription = null, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (i == vm.queueIndex) Cyan else MaterialTheme.colorScheme.onSurface)
                            Text(q.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.removeFromQueue(i) }) { Icon(Icons.Default.Close, contentDescription = null) }
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
            AsyncImage(
                model = t?.cover, contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.weight(1f))
        }
        Text(t?.title ?: "", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(t?.artist ?: "", color = Cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (t?.live == true) {
            Text(stringResource(R.string.live), color = Color(0xFF34D399), fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 16.dp))
        } else {
            val frac = if (vm.duration > 0) vm.position.toFloat() / vm.duration else 0f
            Slider(
                value = drag ?: frac.coerceIn(0f, 1f),
                onValueChange = { drag = it },
                onValueChangeFinished = { drag?.let { vm.seek((it * vm.duration).toLong()) }; drag = null }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmt(vm.position), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(fmt(vm.duration), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.toggleShuffle() }) { Icon(Icons.Default.Shuffle, contentDescription = null, tint = if (vm.shuffle) Cyan else MaterialTheme.colorScheme.onSurface) }
            IconButton(onClick = { vm.prev() }) { Icon(Icons.Default.SkipPrevious, contentDescription = null, modifier = Modifier.size(36.dp)) }
            FilledIconButton(onClick = { vm.toggle() }, modifier = Modifier.size(68.dp)) {
                Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = { vm.next() }) { Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(36.dp)) }
            IconButton(onClick = { vm.cycleRepeat() }) {
                Icon(
                    if (vm.repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    contentDescription = null,
                    tint = if (vm.repeat != Player.REPEAT_MODE_OFF) Cyan else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (t != null) {
                val fav = t.id in vm.favIds
                IconButton(onClick = { vm.toggleFav(t) }) { Icon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, contentDescription = null, tint = if (fav) Color(0xFFFF3B6B) else MaterialTheme.colorScheme.onSurface) }
                IconButton(onClick = { vm.pickFor = t }) { Icon(Icons.Default.Add, contentDescription = null) }
            }
        }
    }
}
