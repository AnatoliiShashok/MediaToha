package com.mediatoha.app

import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

val http: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
}

/** Short timeouts for the fallback tiers so a dead tier does not stall playback for long. */
private val fastHttp: OkHttpClient by lazy {
    http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
}

/** Bridge between NewPipe Extractor and OkHttp. */
class NpDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
        val b = okhttp3.Request.Builder()
            .method(request.httpMethod(), body)
            .url(request.url())
            .header("User-Agent", UA)
        for ((k, vs) in request.headers()) {
            b.removeHeader(k)
            vs.forEach { b.addHeader(k, it) }
        }
        http.newCall(b.build()).execute().use { r ->
            if (r.code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
        }
    }
}

data class SearchResult(val tracks: List<Track>, val next: Page?, val handler: SearchQueryHandler?)

/** What went wrong while talking to YouTube (used to show a clear message to the user). */
enum class Kind { BOT, NETWORK, UNAVAILABLE, NO_STREAM }

class YtError(val kind: Kind, message: String, cause: Throwable? = null) : IOException(message, cause)

/** The ways we try to get an audio stream, in order. */
enum class Tier { NEWPIPE, ANDROID, TV, PIPED }

class StreamUrl(val url: String, val ua: String, val tier: Tier, val at: Long = System.currentTimeMillis())

object Yt {
    private val service get() = ServiceList.YouTube

    // Update these if the Android tier stops working (YouTube client version).
    private const val ANDROID_VER = "19.44.38"
    private const val ANDROID_UA = "com.google.android.youtube/$ANDROID_VER (Linux; U; Android 14; en_US) gzip"

    private val qUk = listOf("українські хіти", "українська музика новинки", "ukrainian pop", "українські пісні", "ukrainian rock", "українська поп музика 2025")
    private val qEs = listOf("éxitos 2025", "música latina éxitos", "reggaeton éxitos", "pop español", "éxitos españoles", "bachata éxitos", "latin pop")
    private val qEn = listOf("pop hits", "rock hits", "dance hits", "hip hop hits", "electronic music", "indie pop", "lofi beats", "jazz classics", "80s hits", "90s hits", "2000s hits", "r&b hits", "chill music", "house music", "soul classics", "country hits", "k-pop hits", "metal hits")
    private val pipedHosts = listOf("https://pipedapi.kavin.rocks", "https://pipedapi.adminforge.de", "https://api.piped.private.coffee")

    private fun hi(u: String?): String? = u?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")

    private fun List<InfoItem>.toTracks(): List<Track> = mapNotNull { it as? StreamInfoItem }.mapNotNull { s ->
        val id = Regex("[?&]v=([\\w-]{11})").find(s.url)?.groupValues?.get(1) ?: return@mapNotNull null
        Track(
            id = id,
            title = s.name,
            artist = (s.uploaderName ?: "").removeSuffix(" - Topic"),
            cover = hi(s.thumbnails.lastOrNull()?.url),
            durationSec = s.duration.coerceAtLeast(0)
        )
    }

    suspend fun search(q: String, songs: Boolean = true): SearchResult = withContext(Dispatchers.IO) {
        val h = service.searchQHFactory.fromQuery(q, if (songs) listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS) else emptyList(), "")
        val info = SearchInfo.getInfo(service, h)
        SearchResult(info.relatedItems.toTracks(), info.nextPage, h)
    }

    suspend fun more(r: SearchResult): SearchResult = withContext(Dispatchers.IO) {
        val p = r.next ?: return@withContext SearchResult(emptyList(), null, r.handler)
        val page = SearchInfo.getMoreItems(service, r.handler, p)
        SearchResult(page.items.toTracks(), page.nextPage, r.handler)
    }

    /** Random music from YouTube; different on every call (queries from the previous call are avoided). */
    suspend fun hits(lang: String): List<Track> = coroutineScope {
        val last = Prefs.lastQ
        fun rnd(l: List<String>): String = l.filter { it !in last }.ifEmpty { l }.random()
        val primary = if (lang == "es") qEs else qUk
        val other = if (lang == "es") qUk else qEs
        val qs = listOf(rnd(primary), rnd(qEn), rnd(qEn + other)).distinct()
        Prefs.lastQ = qs
        qs.map { q -> async { runCatching { search(q).tracks }.getOrDefault(emptyList()) } }
            .awaitAll().flatten()
            .distinctBy { it.id }
            .filter { it.durationSec == 0L || it.durationSec in 30..900 }
            .shuffled().take(30)
    }

    // ------------------------------------------------------------------ stream resolution (with fallbacks)

    private val cache = ConcurrentHashMap<String, StreamUrl>()
    private val skip = ConcurrentHashMap<String, MutableSet<Tier>>()
    private val fails = ConcurrentHashMap<Tier, Int>()

    /** The URL for [id] turned out to be bad (403/410...): forget it and avoid the tier that produced it next time. */
    fun invalidate(id: String) {
        cache.remove(id)?.let { skip.getOrPut(id) { ConcurrentHashMap.newKeySet() }.add(it.tier) }
    }

    /** Playback failed for good: forget everything about [id] so the next attempt starts from scratch. */
    fun forget(id: String) {
        cache.remove(id)
        skip.remove(id)
    }

    private fun rank(k: Kind) = when (k) { Kind.UNAVAILABLE -> 4; Kind.BOT -> 3; Kind.NETWORK -> 2; Kind.NO_STREAM -> 1 }

    /** Blocking: called on the player's loading thread. Tries NewPipe, Android InnerTube, TV InnerTube, then Piped. */
    fun stream(id: String): StreamUrl {
        cache[id]?.let { if (System.currentTimeMillis() - it.at < 4 * 3600_000L) return it }
        val skipped = skip[id].orEmpty()
        val order = Tier.values().filter { it !in skipped }.sortedBy { if ((fails[it] ?: 0) >= 2) 1 else 0 }
        var worst: YtError? = null
        for (t in order) {
            try {
                val s = when (t) {
                    Tier.NEWPIPE -> viaNewPipe(id)
                    Tier.ANDROID -> viaInnerTube(id, true)
                    Tier.TV -> viaInnerTube(id, false)
                    Tier.PIPED -> viaPiped(id)
                }
                fails[t] = 0
                cache[id] = s
                return s
            } catch (e: Exception) {
                val ye = classify(e)
                if (ye.kind == Kind.NO_STREAM || ye.kind == Kind.BOT) fails[t] = (fails[t] ?: 0) + 1
                val w = worst
                if (w == null || rank(ye.kind) > rank(w.kind)) worst = ye
            }
        }
        skip.remove(id)
        throw worst ?: YtError(Kind.NO_STREAM, "no stream for $id")
    }

    private fun viaNewPipe(id: String): StreamUrl {
        val info = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$id")
        val all = info.audioStreams.filter { it.isUrl }
        val prog = all.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.ifEmpty { all }
        val best = prog.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
            ?: prog.maxByOrNull { it.averageBitrate }
            ?: throw YtError(Kind.NO_STREAM, "NewPipe: no audio stream")
        return StreamUrl(best.content, UA, Tier.NEWPIPE)
    }

    /** Direct call to YouTube's InnerTube "player" endpoint as the Android app or as an embedded TV player. */
    private fun viaInnerTube(id: String, android: Boolean): StreamUrl {
        val client = JSONObject().put("hl", "en").put("gl", "US")
        val ua: String
        val clientNo: String
        val clientVer: String
        if (android) {
            ua = ANDROID_UA; clientNo = "3"; clientVer = ANDROID_VER
            client.put("clientName", "ANDROID").put("clientVersion", ANDROID_VER)
                .put("androidSdkVersion", 34).put("osName", "Android").put("osVersion", "14").put("platform", "MOBILE")
        } else {
            ua = UA; clientNo = "85"; clientVer = "2.0"
            client.put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER").put("clientVersion", "2.0")
        }
        val ctx = JSONObject().put("client", client)
        if (!android) ctx.put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
        val body = JSONObject().put("videoId", id).put("context", ctx).put("contentCheckOk", true).put("racyCheckOk", true)
        val req = okhttp3.Request.Builder()
            .url("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", ua)
            .header("X-YouTube-Client-Name", clientNo)
            .header("X-YouTube-Client-Version", clientVer)
            .header("Origin", "https://www.youtube.com")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val text = fastHttp.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw YtError(Kind.NO_STREAM, "InnerTube HTTP ${r.code}")
            r.body!!.string()
        }
        val j = JSONObject(text)
        val ps = j.optJSONObject("playabilityStatus")
        val status = ps?.optString("status") ?: ""
        if (status != "OK") {
            val reason = ps?.optString("reason").orEmpty()
            val kind = if (reason.contains("bot", true) || status == "LOGIN_REQUIRED") Kind.BOT else Kind.UNAVAILABLE
            throw YtError(kind, "InnerTube $status: $reason")
        }
        val arr = j.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?: throw YtError(Kind.NO_STREAM, "InnerTube: no formats")
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("mimeType").startsWith("audio/") && it.optString("url").isNotBlank() }
        val best = list.filter { it.optString("mimeType").startsWith("audio/mp4") }.maxByOrNull { it.optInt("bitrate") }
            ?: list.maxByOrNull { it.optInt("bitrate") }
            ?: throw YtError(Kind.NO_STREAM, "InnerTube: no direct audio url")
        return StreamUrl(best.getString("url"), ua, if (android) Tier.ANDROID else Tier.TV)
    }

    /** Last resort: public Piped instances (unstable, but independent from YouTube clients). */
    private fun viaPiped(id: String): StreamUrl {
        for (h in pipedHosts) {
            try {
                val req = okhttp3.Request.Builder().url("$h/streams/$id").header("User-Agent", UA).build()
                val text = fastHttp.newCall(req).execute().use { r -> if (r.isSuccessful) r.body!!.string() else null } ?: continue
                val arr = JSONObject(text).optJSONArray("audioStreams") ?: continue
                val l = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("url").isNotBlank() }
                val best = l.maxByOrNull { it.optInt("bitrate") } ?: continue
                return StreamUrl(best.getString("url"), UA, Tier.PIPED)
            } catch (_: Exception) {
            }
        }
        throw YtError(Kind.NO_STREAM, "Piped: no stream")
    }

    /** Turns any exception into a [YtError] with a user-meaningful [Kind]. */
    fun classify(e: Throwable): YtError {
        if (e is YtError) return e
        var c: Throwable? = e
        while (c != null) {
            when (c) {
                is SignInConfirmNotBotException, is ReCaptchaException -> return YtError(Kind.BOT, c.message ?: "bot check", e)
                is ContentNotAvailableException -> return YtError(Kind.UNAVAILABLE, c.message ?: "unavailable", e)
                is UnknownHostException, is ConnectException, is SocketTimeoutException -> return YtError(Kind.NETWORK, c.message ?: "network", e)
            }
            c = c.cause
        }
        val m = e.message.orEmpty()
        return if (m.contains("not a bot", true) || m.contains("confirm you", true)) YtError(Kind.BOT, m, e)
        else YtError(Kind.NO_STREAM, m.ifBlank { e.javaClass.simpleName }, e)
    }
}

object RadioApi {
    private val hosts = listOf("de1", "de2", "fi1", "nl1").map { "https://$it.api.radio-browser.info" }
    private val regions = mapOf(
        "ua" to listOf("UA"), "es" to listOf("ES"),
        "eu" to listOf("DE", "FR", "IT", "GB", "PL", "PT", "NL", "RO")
    )
    private val fallback = mapOf(
        "ua" to listOf("Radio ROKS" to "https://online.radioroks.ua/RadioROKS", "Hit FM" to "https://online.hitfm.ua/HitFM", "Kiss FM" to "https://online.kissfm.ua/KissFM", "Українське радіо" to "https://radio.ukr.radio/ur1-mp3"),
        "es" to listOf("Los40" to "https://playerservices.streamtheworld.com/api/livestream-redirect/LOS40_SC", "Cadena Dial" to "https://playerservices.streamtheworld.com/api/livestream-redirect/CADENADIAL_SC", "Europa FM" to "https://playerservices.streamtheworld.com/api/livestream-redirect/EUROPAFM_SC"),
        "eu" to listOf("SomaFM Groove Salad" to "https://ice1.somafm.com/groovesalad-128-mp3", "Radio Paradise" to "https://stream.radioparadise.com/mp3-128", "SomaFM Secret Agent" to "https://ice1.somafm.com/secretagent-128-mp3")
    )

    suspend fun stations(region: String, q: String = ""): List<Track> = withContext(Dispatchers.IO) {
        val codes = regions[region] ?: listOf("UA")
        val lim = if (codes.size > 1) 15 else 100
        val name = if (q.isNotBlank()) "&name=" + URLEncoder.encode(q, "UTF-8") else ""
        val all = codes.map { c ->
            async { fetch("/json/stations/search?countrycode=$c&hidebroken=true&order=clickcount&reverse=true&limit=$lim$name") }
        }.awaitAll().flatten().distinctBy { it.url }
        if (all.isNotEmpty()) all
        else (fallback[region] ?: emptyList())
            .filter { it.first.contains(q, ignoreCase = true) }
            .map { Track(id = "fb_" + it.second.hashCode(), title = it.first, artist = "★", cover = null, live = true, url = it.second) }
    }

    private fun fetch(path: String): List<Track> {
        for (h in hosts) {
            try {
                val req = okhttp3.Request.Builder().url(h + path).header("User-Agent", "MediaToha/5.2").build()
                http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        val arr = JSONArray(r.body!!.string())
                        return (0 until arr.length()).mapNotNull { i ->
                            val o = arr.getJSONObject(i)
                            val url = o.optString("url_resolved").ifBlank { o.optString("url") }
                            if (url.isBlank() || o.optInt("hls") == 1) null
                            else Track(
                                id = o.optString("stationuuid"),
                                title = o.optString("name").trim(),
                                artist = listOf(o.optString("state"), o.optString("countrycode")).filter { it.isNotBlank() }.joinToString(", "),
                                cover = o.optString("favicon").ifBlank { null },
                                live = true,
                                url = url
                            )
                        }.filter { it.title.isNotBlank() }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }
}
