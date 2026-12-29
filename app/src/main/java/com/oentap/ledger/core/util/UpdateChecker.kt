package com.oentap.ledger.core.util

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 远端最新版本（GitHub Releases latest 接口的解析结果）。
 *
 * @param versionCode 由 tag 里的 v0.0.N 解析出的版本号，与 app/build.gradle.kts 的 versionCode 同一套编号；
 *                    解析失败时为 0，调用方按「无新版」处理。
 * @param versionName 去掉前缀 v 的 tag，如 0.0.30-Beta，用于关于页对话框标题。
 * @param tag         接口返回的原始 tag，如 v0.0.30-Beta。
 * @param url         发布页地址（html_url），「立即更新」时用浏览器打开。
 */
data class RemoteVersion(
    val versionCode: Int,
    val versionName: String,
    val tag: String,
    val url: String
)

/**
 * 检查更新（原版关于页「检查更新」走自家接口，这里对齐 GitHub Releases）。
 *
 * - 接口：GET https://api.github.com/repos/Eddyxyc/OenTap/releases/latest；
 * - 版本号规则：tag 形如 v0.0.N-Beta，N 即 app/build.gradle.kts 里的 versionCode（当前 30）；
 * - 网络：复用项目已有的 okhttp3，超时 10 秒；GitHub API 必须带 User-Agent，否则返回 403；
 * - JSON：org.json.JSONObject（Android 自带，无需新增依赖）；
 * - 缓存：独立 SharedPreferences 文件 xxjz_update，保存上次查到的版本与用户忽略的版本号，
 *   与 [com.oentap.ledger.core.Settings] 的设置项存储分开，互不影响。
 */
object UpdateChecker {

    private const val API_URL = "https://api.github.com/repos/Eddyxyc/OenTap/releases/latest"
    private const val USER_AGENT = "OenTap-update-check"

    /** tag 里的版本号：v0.0.30-Beta -> 30 */
    private val VERSION_PATTERN = Regex("v0\\.0\\.(\\d+)")

    private const val PREFS_NAME = "xxjz_update"
    private const val KEY_VERSION_CODE = "update_version_code"
    private const val KEY_VERSION_NAME = "update_version_name"
    private const val KEY_URL = "update_url"
    private const val KEY_IGNORE_VERSION_CODE = "ignore_version_code"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * 拉取远端最新版本。
     *
     * 网络失败、HTTP 非 2xx、JSON 解析失败都返回 null（关于页提示「检查更新失败」）；
     * tag 里解析不出 v0.0.N 时返回 versionCode=0 的 [RemoteVersion]（按「无新版」处理）。
     */
    suspend fun fetch(): RemoteVersion? = withContext(Dispatchers.IO) {
        try {
            request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 没有网络、超时、接口异常：统一交给调用方提示检查失败
            android.util.Log.w("XxUpdate", "fetch failed", e)
            null
        }
    }

    /** 同步请求 + 解析（只在 IO 线程里调用）。 */
    private fun request(): RemoteVersion? {
        val httpRequest = Request.Builder()
            .url(API_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body?.string() ?: return null
            val json = JSONObject(text)
            val tag = json.optString("tag_name").trim()
            val url = json.optString("html_url").trim()
            if (tag.isEmpty() || url.isEmpty()) return null
            // tag 不符合 v0.0.N-Beta 时 versionCode 记 0：关于页按「无新版」处理
            val versionCode = VERSION_PATTERN.find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            return RemoteVersion(
                versionCode = versionCode,
                versionName = tag.removePrefix("v"),
                tag = tag,
                url = url
            )
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 上次查到的远端 versionCode；没有缓存返回 0。 */
    fun cachedVersionCode(context: Context): Int = prefs(context).getInt(KEY_VERSION_CODE, 0)

    /** 上次查到的远端版本（含版本名与下载地址）；没有缓存返回 null。 */
    fun cached(context: Context): RemoteVersion? {
        val sp = prefs(context)
        val versionCode = sp.getInt(KEY_VERSION_CODE, 0)
        if (versionCode <= 0) return null
        val versionName = sp.getString(KEY_VERSION_NAME, null) ?: return null
        val url = sp.getString(KEY_URL, null) ?: return null
        return RemoteVersion(
            versionCode = versionCode,
            versionName = versionName,
            tag = "v" + versionName,
            url = url
        )
    }

    /** 保存本次查到的版本，下次进入关于页时就能直接显示「有新版本！」。 */
    fun save(context: Context, remote: RemoteVersion) {
        prefs(context).edit()
            .putInt(KEY_VERSION_CODE, remote.versionCode)
            .putString(KEY_VERSION_NAME, remote.versionName)
            .putString(KEY_URL, remote.url)
            .apply()
    }

    /** 用户点「忽略」：记住该版本号，之后不再提示（出现更高版本时仍会提示）。 */
    fun ignore(context: Context, versionCode: Int) {
        prefs(context).edit().putInt(KEY_IGNORE_VERSION_CODE, versionCode).apply()
    }

    /** 该版本是否已被用户忽略。 */
    fun isIgnored(context: Context, versionCode: Int): Boolean =
        versionCode > 0 && prefs(context).getInt(KEY_IGNORE_VERSION_CODE, 0) == versionCode
}
