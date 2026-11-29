package com.mediatoha.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.guava.future
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Fail fast on errors that a retry with the same URL cannot fix (expired link, our own resolve errors). */
@UnstableApi
private class FastFail : DefaultLoadErrorHandlingPolicy(2) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val chain = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }
        if (chain.any { it is YtError }) return C.TIME_UNSET
        val http = chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (http != null && http.responseCode in listOf(403, 404, 410)) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

/**
 * Background playback + notification/lock-screen controls + Android Auto browse tree.
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val catalog = ConcurrentHashMap<String, MediaItem>()
    private val searchCache = ConcurrentHashMap<String, List<MediaItem>>()
    private val childCache = ConcurrentHashMap<String, Pair<Long, List<MediaItem>>>()
    private val retries = HashMap<String, Int>()
    private var lastLogged: String? = null
    private lateinit var dao: AppDao

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(wrapLocale(base))
    }

    override fun onCreate() {
        super.onCreate()
        dao = Graph.db(this).dao()

        // The User-Agent is set per request in resolve(), so the factory must not force one.
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
        val upstream = DefaultDataSource.Factory(this, httpFactory)
        val resolving = ResolvingDataSource.Factory(upstream, ResolvingDataSource.Resolver { spec -> resolve(spec) })

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving).setLoadErrorHandlingPolicy(FastFail()))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    val item = player.currentMediaItem
                    val t = item?.toTrack()
                    if (t != null && item != null && item.mediaId != lastLogged) {
                        lastLogged = item.mediaId
                        scope.launch(Dispatchers.IO) {
                            dao.put(t.toSaved("hist"))
                            dao.pruneHistory()
                        }
                    }
                }
                saveQueue()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { saveQueue() }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) { saveQueue() }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) retries.clear()
            }

            override fun onPlayerError(error: PlaybackException) { handleError(error) }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                EqController.attach(audioSessionId)
            }
        })
        EqController.attach(player.audioSessionId)
        restoreQueue()

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(open)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away from recents stops the music unless "keep playing" is on in the Menu.
        if (!Prefs.keepPlaying || !player.playWhenReady || player.mediaItemCount == 0) {
            saveQueue()
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        saveQueue()
        EqController.release()
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ errors, retries

    private fun handleError(error: PlaybackException) {
        val chain = generateSequence<Throwable>(error) { it.cause }.toList()
        val id = player.currentMediaItem?.localConfiguration?.uri?.toString()
            ?.takeIf { it.startsWith("yt://") }?.removePrefix("yt://")
        val http = chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()

        // Expired / refused stream URL: get a fresh one (from another tier) and continue from the same position.
        if (id != null && http != null && http.responseCode in listOf(403, 404, 410) && (retries[id] ?: 0) < 2) {
            retries[id] = (retries[id] ?: 0) + 1
            Yt.invalidate(id)
            player.prepare()
            return
        }

        val kind = chain.filterIsInstance<YtError>().firstOrNull()?.kind
        Notice.post(
            when (kind) {
                Kind.BOT -> R.string.err_bot
                Kind.NETWORK -> R.string.err_network
                Kind.UNAVAILABLE -> R.string.err_unavailable
                Kind.NO_STREAM -> R.string.err_no_stream
                null -> R.string.err_playback
            }
        )
        if (id != null) Yt.forget(id)
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        }
    }

    /** yt://VIDEOID  ->  real audio URL (resolved lazily, on the loading thread, with fallbacks). */
    private fun resolve(spec: DataSpec): DataSpec {
        val u = spec.uri.toString()
        if (!u.startsWith("yt://")) {
            return spec.buildUpon().setHttpRequestHeaders(spec.httpRequestHeaders + mapOf("User-Agent" to UA)).build()
        }
        val id = u.removePrefix("yt://")
        val s = try {
            Yt.stream(id)
        } catch (e: Exception) {
            throw Yt.classify(e)
        }
        return spec.buildUpon()
            .setUri(Uri.parse(s.url))
            .setHttpRequestHeaders(
                mapOf("User-Agent" to s.ua, "Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/")
            )
            .build()
    }

    // ------------------------------------------------------------------ queue persistence

    private fun saveQueue() {
        val n = player.mediaItemCount
        if (n == 0) { Prefs.queue = ""; return }
        val arr = JSONArray()
        for (i in 0 until minOf(n, 200)) player.getMediaItemAt(i).toTrack()?.let { arr.put(it.toJson()) }
        Prefs.queue = JSONObject()
            .put("items", arr)
            .put("index", player.currentMediaItemIndex)
            .put("pos", player.currentPosition.coerceAtLeast(0L))
            .toString()
    }

    private fun restoreQueue() {
        val raw = Prefs.queue
        if (raw.isBlank()) return
        try {
            val j = JSONObject(raw)
            val a = j.getJSONArray("items")
            val items = (0 until a.length()).map { trackFromJson(a.getJSONObject(it)).toMediaItem() }
            if (items.isNotEmpty()) {
                player.setMediaItems(items, j.optInt("index", 0).coerceIn(0, items.size - 1), j.optLong("pos", 0L))
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ Android Auto browse tree

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build()
        )
        .build()

    private fun MediaItem.withUri(): MediaItem =
        if (localConfiguration != null) this
        else buildUpon().setUri(if (mediaId.startsWith("yt:")) "yt://" + mediaId.removePrefix("yt:") else null).build()

    private fun <T> List<T>.pageOf(page: Int, size: Int): List<T> {
        val from = (page.toLong() * size).coerceIn(0L, this.size.toLong()).toInt()
        val to = (from.toLong() + size).coerceIn(0L, this.size.toLong()).toInt()
        return subList(from, to)
    }

    /** Full list for a browse node, cached for a minute so that page 0, 1, 2... are consistent. */
    private suspend fun children(parentId: String): List<MediaItem> {
        childCache[parentId]?.let { (ts, l) -> if (System.currentTimeMillis() - ts < 60_000L) return l }
        val items: List<MediaItem> = when {
            parentId == "root" -> listOf(
                folder("hits", getString(R.string.hits)),
                folder("radio", getString(R.string.radio)),
                folder("fav", getString(R.string.favorites)),
                folder("hist", getString(R.string.history))
            )
            parentId == "hits" -> runCatching { Yt.hits(Prefs.uiLang()) }.getOrDefault(emptyList()).map { it.toMediaItem() }
            parentId == "radio" -> listOf(
                folder("radio_ua", getString(R.string.reg_ua)),
                folder("radio_es", getString(R.string.reg_es)),
                folder("radio_eu", getString(R.string.reg_eu))
            )
            parentId.startsWith("radio_") -> RadioApi.stations(parentId.removePrefix("radio_")).map { it.toMediaItem() }
            parentId == "fav" -> dao.get("fav", 500).map { it.toTrack().toMediaItem() }
            parentId == "hist" -> dao.get("hist", 100).map { it.toTrack().toMediaItem() }
            else -> emptyList()
        }
        items.forEach { catalog[it.mediaId] = it }
        childCache[parentId] = System.currentTimeMillis() to items
        return items
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder("root", getString(R.string.app_name)), params))

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = catalog[mediaId]
            return Futures.immediateFuture(
                if (item != null) LibraryResult.ofItem(item, null)
                else LibraryResult.ofError<MediaItem>(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
            parentId: String, page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future(Dispatchers.IO) {
            LibraryResult.ofItemList(ImmutableList.copyOf(children(parentId).pageOf(page, pageSize)), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { catalog[it.mediaId] ?: it.withUri() }.toMutableList())

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
            query: String, params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        var res = Yt.search(query)
                        val all = res.tracks.toMutableList()
                        repeat(2) {
                            if (res.next != null) {
                                res = Yt.more(res)
                                all += res.tracks
                            }
                        }
                        all.distinctBy { it.id }.map { it.toMediaItem() }
                    }.getOrDefault(emptyList())
                }
                r.forEach { catalog[it.mediaId] = it }
                searchCache[query] = r
                session.notifySearchResultChanged(browser, query, r.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
            query: String, page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(
                LibraryResult.ofItemList(ImmutableList.copyOf(searchCache[query].orEmpty().pageOf(page, pageSize)), params)
            )
    }
}
