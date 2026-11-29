package com.mediatoha.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Looks for a newer signed APK in the GitHub Releases of [REPO], downloads it and starts the installer. */
object Updater {
    /** owner/repository that publishes the releases. Change it if your repository has another name. */
    const val REPO = "AnatoliiShashok/MediaToha"

    data class Info(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    private fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").split('.', '-').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The newest release if it is newer than this app AND already has an APK attached; otherwise null. */
    suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
        val req = okhttp3.Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MediaToha-Updater")
            .build()
        val text = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@withContext null
            r.body!!.string()
        }
        val j = JSONObject(text)
        val tag = j.optString("tag_name")
        if (tag.isBlank() || !isNewer(tag, currentVersion(ctx))) return@withContext null
        val assets = j.optJSONArray("assets") ?: return@withContext null
        var apk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) { apk = a; break }
        }
        val a = apk ?: return@withContext null
        Info(
            version = tag.removePrefix("v"),
            notes = j.optString("body"),
            url = a.getString("browser_download_url"),
            size = a.optLong("size"),
            sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
        )
    }

    suspend fun download(ctx: Context, info: Info, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "MediaToha-${info.version}.apk")
        val req = okhttp3.Request.Builder().url(info.url).header("User-Agent", "MediaToha-Updater").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: info.size
            val md = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256 != null && !hex.equals(info.sha256, ignoreCase = true)) {
                out.delete()
                throw IOException("checksum mismatch")
            }
        }
        out
    }

    /** Returns false when the user first has to allow installs from this app (the settings screen is opened). */
    fun install(ctx: Context, apk: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }
}
