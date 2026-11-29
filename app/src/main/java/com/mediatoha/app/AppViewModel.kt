package com.mediatoha.app

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import java.io.File
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.await
import org.json.JSONArray
import org.json.JSONObject

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = Graph.db(app).dao()
    private var controller: MediaController? = null

    // ---- player state
    var current by mutableStateOf<Track?>(null); private set
    var isPlaying by mutableStateOf(false); private set
    var shuffle by mutableStateOf(false); private set
    var repeat by mutableStateOf(Player.REPEAT_MODE_OFF); private set
    var queue by mutableStateOf<List<Track>>(emptyList()); private set
    var queueIndex by mutableStateOf(0); private set
    var position by mutableStateOf(0L); private set
    var duration by mutableStateOf(0L); private set

    // ---- home / search / radio
    var hits by mutableStateOf<List<Track>>(emptyList()); private set
    var hitsLoading by mutableStateOf(false); private set
    var query by mutableStateOf(""); private set
    var results by mutableStateOf<List<Track>>(emptyList()); private set
    var searching by mutableStateOf(false); private set
    var searchError by mutableStateOf<Int?>(null); private set
    var hasMore by mutableStateOf(false); private set
    var region by mutableStateOf(Prefs.region.ifBlank { if (Prefs.uiLang() == "es") "es" else "ua" }); private set
    var stations by mutableStateOf<List<Track>>(emptyList()); private set
    var radioLoading by mutableStateOf(false); private set

    // ---- library / settings
    var favIds by mutableStateOf<Set<String>>(emptySet()); private set
    val favorites: Flow<List<Track>> = dao.observe("fav", 1000).map { l -> l.map { it.toTrack() } }
    val history: Flow<List<Track>> = dao.observe("hist", 60).map { l -> l.map { it.toTrack() } }
    val playlists: Flow<List<PlaylistE>> = dao.playlists()
    var pickFor by mutableStateOf<Track?>(null)
    var eq by mutableStateOf(Prefs.eqDb); private set
    var sleepMin by mutableStateOf(0); private set
    var theme by mutableStateOf(Prefs.theme); private set
    private var repeatAuto = false
    var update by mutableStateOf<Updater.Info?>(null); private set
    var updateProgress by mutableStateOf<Float?>(null); private set
    private var pendingApk: File? = null

    private var sr: SearchResult? = null
    private var searchJob: Job? = null
    private var radioJob: Job? = null
    private var sleepJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { sync(player) }
    }

    init {
        viewModelScope.launch {
            try {
                val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
                val c = MediaController.Builder(app, token).buildAsync().await()
                controller = c
                c.addListener(listener)
                sync(c)
            } catch (_: Exception) {
            }
            while (isActive) {
                controller?.let { c ->
                    position = c.currentPosition.coerceAtLeast(0L)
                    duration = if (c.duration == C.TIME_UNSET) 0L else c.duration
                }
                delay(500)
            }
        }
        viewModelScope.launch { dao.observe("fav", 1000).collect { l -> favIds = l.map { it.id }.toSet() } }
        loadHits()
        loadRadio(region, "")
        checkUpdate()
    }

    private fun sync(p: Player) {
        current = p.currentMediaItem?.toTrack()
        isPlaying = p.isPlaying
        shuffle = p.shuffleModeEnabled
        repeat = p.repeatMode
        queue = (0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).toTrack() }
        queueIndex = p.currentMediaItemIndex
    }

    // ---- playback
    /** [loop] = true (playlists): the list restarts from the first track after the last one. */
    fun play(list: List<Track>, index: Int, loop: Boolean = false) {
        val c = controller ?: return
        if (loop) {
            c.repeatMode = Player.REPEAT_MODE_ALL
            repeatAuto = true
        } else if (repeatAuto) {
            c.repeatMode = Player.REPEAT_MODE_OFF
            repeatAuto = false
        }
        c.setMediaItems(list.map { it.toMediaItem() }, index, 0L)
        c.prepare()
        c.play()
    }
    fun toggle() {
        controller?.let {
            if (it.isPlaying) it.pause()
            else {
                if (it.playbackState == Player.STATE_IDLE) it.prepare()
                it.play()
            }
        }
    }
    fun next() { controller?.seekToNextMediaItem() }
    fun prev() { controller?.seekToPreviousMediaItem() }
    fun seek(ms: Long) { controller?.seekTo(ms) }
    fun playIndex(i: Int) {
        controller?.let {
            it.seekTo(i, 0L)
            if (it.playbackState == Player.STATE_IDLE) it.prepare()
            it.play()
        }
    }
    fun removeFromQueue(i: Int) { controller?.removeMediaItem(i) }
    fun addToQueue(t: Track) {
        val c = controller ?: return
        val empty = c.mediaItemCount == 0
        c.addMediaItem(t.toMediaItem())
        if (empty) { c.prepare(); c.play() }
    }
    /** Stops playback completely and clears the queue (the notification disappears). */
    fun stopPlayback() {
        controller?.let {
            it.pause()
            it.stop()
            it.clearMediaItems()
        }
    }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun cycleRepeat() {
        repeatAuto = false
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    // ---- home / search / radio
    fun loadHits() {
        viewModelScope.launch {
            hitsLoading = true
            hits = runCatching { Yt.hits(Prefs.uiLang()) }.getOrDefault(emptyList())
            hitsLoading = false
        }
    }

    fun search(q: String) {
        query = q.trim()
        if (query.length < 2) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            searching = true
            searchError = null
            try {
                val r = Yt.search(query)
                sr = r
                results = r.tracks.distinctBy { it.id }
                hasMore = r.next != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results = emptyList(); hasMore = false
                searchError = when (Yt.classify(e).kind) {
                    Kind.BOT -> R.string.err_bot
                    Kind.NETWORK -> R.string.err_network
                    else -> R.string.error_search
                }
            }
            searching = false
        }
    }

    fun searchMore() {
        val r = sr ?: return
        if (r.next == null || searching) return
        viewModelScope.launch {
            searching = true
            try {
                val m = Yt.more(r)
                sr = m
                results = (results + m.tracks).distinctBy { it.id }
                hasMore = m.next != null && m.tracks.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                hasMore = false
            }
            searching = false
        }
    }

    fun loadRadio(r: String, q: String) {
        region = r
        Prefs.region = r
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            radioLoading = true
            stations = RadioApi.stations(r, q)
            radioLoading = false
        }
    }

    // ---- library
    fun toggleFav(t: Track) {
        viewModelScope.launch { if (t.id in favIds) dao.remove("fav", t.id) else dao.put(t.toSaved("fav")) }
    }
    fun createPlaylist(name: String, first: Track? = null) {
        viewModelScope.launch {
            val id = dao.addPlaylist(PlaylistE(name = name.trim()))
            first?.let { dao.addToPlaylist(it.toPT(id)) }
        }
    }
    fun addToPlaylist(pid: Long, t: Track) { viewModelScope.launch { dao.addToPlaylist(t.toPT(pid)) } }
    fun deletePlaylist(id: Long) { viewModelScope.launch { dao.clearPlaylist(id); dao.delPlaylist(id) } }
    fun removeFromPlaylist(pid: Long, t: Track) { viewModelScope.launch { dao.removeFromPlaylist(pid, t.id) } }
    fun playlistTracks(id: Long): Flow<List<Track>> = dao.observePlaylist(id).map { l -> l.map { it.toTrack() } }

    // ---- app updates from GitHub Releases
    fun checkUpdate(manual: Boolean = false) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (!manual && now - Prefs.lastUpdateCheck < 6 * 3600_000L) return@launch
            try {
                val info = Updater.check(getApplication<Application>())
                Prefs.lastUpdateCheck = now
                if (info != null) update = info
                else if (manual) Notice.post(R.string.update_latest)
            } catch (e: Exception) {
                if (manual) Notice.post(R.string.update_failed)
            }
        }
    }

    fun dismissUpdate() { update = null; updateProgress = null }

    fun installUpdate() {
        val info = update ?: return
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                updateProgress = 0f
                val apk = pendingApk?.takeIf { it.exists() && it.name.contains(info.version) }
                    ?: Updater.download(app, info) { updateProgress = it }
                pendingApk = apk
                updateProgress = null
                if (Updater.install(app, apk)) update = null
            } catch (e: Exception) {
                updateProgress = null
                Notice.post(R.string.update_failed)
            }
        }
    }

    // ---- backup (favorites + playlists as a JSON file)
    private suspend fun buildBackup(): String = withContext(Dispatchers.IO) {
        val favs = JSONArray()
        dao.get("fav", 100000).forEach { favs.put(it.toTrack().toJson()) }
        val pls = JSONArray()
        dao.allPlaylists().forEach { p ->
            val tr = JSONArray()
            dao.playlistTracksList(p.id).forEach { tr.put(it.toTrack().toJson()) }
            pls.put(JSONObject().put("name", p.name).put("tracks", tr))
        }
        JSONObject().put("app", "MediaToha").put("version", 1).put("favorites", favs).put("playlists", pls).toString(2)
    }

    private suspend fun restoreBackup(text: String) = withContext(Dispatchers.IO) {
        val j = JSONObject(text)
        require(j.optString("app") == "MediaToha") { "not a MediaToha backup" }
        val favs = j.optJSONArray("favorites")
        if (favs != null) for (i in 0 until favs.length()) dao.put(trackFromJson(favs.getJSONObject(i)).toSaved("fav"))
        val pls = j.optJSONArray("playlists")
        if (pls != null) {
            val existing = dao.allPlaylists()
            for (i in 0 until pls.length()) {
                val o = pls.getJSONObject(i)
                val name = o.getString("name")
                val pid = existing.firstOrNull { it.name == name }?.id ?: dao.addPlaylist(PlaylistE(name = name))
                val tr = o.getJSONArray("tracks")
                for (k in 0 until tr.length()) dao.addToPlaylist(trackFromJson(tr.getJSONObject(k)).toPT(pid))
            }
        }
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = buildBackup()
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                Notice.post(R.string.backup_saved)
            } catch (e: Exception) {
                Notice.post(R.string.backup_failed)
            }
        }
    }

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                restoreBackup(text)
                Notice.post(R.string.backup_restored)
            } catch (e: Exception) {
                Notice.post(R.string.backup_failed)
            }
        }
    }

    // ---- settings
    fun setLang(code: String) { Prefs.lang = code }
    fun selectTheme(key: String) { theme = key; Prefs.theme = key }
    fun clearHistory() {
        viewModelScope.launch {
            dao.clearList("hist")
            Notice.post(R.string.history_cleared)
        }
    }
    fun setEq(i: Int, db: Int) {
        eq = eq.toMutableList().also { it[i] = db }
        Prefs.eqDb = eq
        EqController.apply(eq)
    }
    fun setEqAll(levels: List<Int>) {
        eq = levels
        Prefs.eqDb = levels
        EqController.apply(levels)
    }
    fun setSleep(min: Int) {
        sleepJob?.cancel()
        sleepMin = min
        if (min == 0) return
        sleepJob = viewModelScope.launch {
            delay(min * 60_000L)
            controller?.pause()
            sleepMin = 0
        }
    }

    override fun onCleared() {
        controller?.release()
        super.onCleared()
    }
}
