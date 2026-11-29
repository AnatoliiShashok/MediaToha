package com.mediatoha.app

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONObject

/** One playable thing: a YouTube video (url == null) or a radio station (url != null). */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val cover: String?,
    val durationSec: Long = 0,
    val live: Boolean = false,
    val url: String? = null
) {
    val isRadio: Boolean get() = url != null
    val mediaId: String get() = if (isRadio) "radio:$id" else "yt:$id"
}

fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(mediaId)
    .setUri(url ?: "yt://$id")
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(cover?.let { Uri.parse(it) })
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply {
                putString("id", id)
                putString("url", url)
                putLong("dur", durationSec)
                putBoolean("live", live)
            })
            .build()
    )
    .build()

fun MediaItem.toTrack(): Track? {
    if (mediaId.isEmpty()) return null
    val m = mediaMetadata
    val e = m.extras
    val id = e?.getString("id") ?: mediaId.substringAfter(':')
    return Track(
        id = id,
        title = m.title?.toString() ?: "",
        artist = m.artist?.toString() ?: "",
        cover = m.artworkUri?.toString(),
        durationSec = e?.getLong("dur") ?: 0L,
        live = e?.getBoolean("live") ?: false,
        url = e?.getString("url")
    )
}

private fun JSONObject.str(k: String): String? = if (isNull(k)) null else getString(k)

fun Track.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("artist", artist)
    .put("cover", cover ?: JSONObject.NULL)
    .put("dur", durationSec).put("live", live)
    .put("url", url ?: JSONObject.NULL)

fun trackFromJson(o: JSONObject): Track = Track(
    id = o.getString("id"),
    title = o.optString("title"),
    artist = o.optString("artist"),
    cover = o.str("cover"),
    durationSec = o.optLong("dur", 0L),
    live = o.optBoolean("live", false),
    url = o.str("url")
)
