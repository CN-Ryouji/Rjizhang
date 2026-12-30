package com.oentap.ledger.core.util

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal data class RemoteVersion(
    val versionName: String,
    val isNewer: Boolean,
    val notes: String,
    val url: String
)

internal object UpdateChecker {
    private const val REPO = "Eddyxyc/OenTap"
    private const val RELEASES = "https://github.com/$REPO/releases"
    private val stableVersion = Regex("[0-9]+[.][0-9]+[.][0-9]+")
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    }

    suspend fun fetch(currentVersion: String): RemoteVersion? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("User-Agent", "OenTap/$currentVersion")
            .header("Accept", "application/vnd.github+json")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                parseRelease(body, currentVersion)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("UpdateChecker", "检查更新失败", e)
            null
        }
    }

    internal fun parseRelease(body: String, currentVersion: String): RemoteVersion? {
        val release = JsonParser.parseString(body).asJsonObject
        val tag = release.get("tag_name")?.asString?.trim() ?: return null
        val version = tag.removePrefix("v")
        if (!stableVersion.matches(version) || !stableVersion.matches(currentVersion)) return null

        // GitHub 标签对应 versionName，Android 的 versionCode 单独递增。
        val remote = version.split('.').map { it.toIntOrNull() ?: return null }
        val local = currentVersion.split('.').map { it.toIntOrNull() ?: return null }
        val different = remote.indices.firstOrNull { remote[it] != local[it] }
        val newer = different != null && remote[different] > local[different]

        val apk = "$RELEASES/download/$tag/OenTap-$version.apk"
        val hasApk = release.getAsJsonArray("assets")?.any {
            it.asJsonObject.get("browser_download_url")?.asString == apk
        } == true
        val notes = release.get("body")?.takeUnless { it.isJsonNull }?.asString.orEmpty().trim()
        return RemoteVersion(version, newer, notes, if (hasApk) apk else "$RELEASES/tag/$tag")
    }
}
