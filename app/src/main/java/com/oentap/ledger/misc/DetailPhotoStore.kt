package com.oentap.ledger.misc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.room.withTransaction
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 账单图片的存储与 JSON 编解码（原版 DetailPhotoModel + h4.b 图片目录的裁剪版）。
 *
 * 约定：
 * - 图片保存在 getExternalFilesDir/photo；
 * - [com.oentap.ledger.data.entity.DetailEntity.img] 存 JSON，兼容两种历史格式：
 *   原版对象格式 {"s":["a.jpg","b.jpg"]}，以及数组格式 ["a.jpg","b.jpg"]；
 * - 新写入统一用原版对象格式，保证与旧数据/导出兼容。
 */
object DetailPhotoStore {

    const val PHOTO_DIR = "photo"

    private val gson = Gson()

    private data class PhotoModel(val s: List<String>)

    /** 图片目录（不存在时创建）。 */
    fun photoDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, PHOTO_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** 新建一个不重名的图片文件。 */
    fun newPhotoFile(context: Context): File {
        val dir = photoDir(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        var file = File(dir, "img_$stamp.jpg")
        var index = 1
        while (file.exists()) {
            file = File(dir, "img_${stamp}_$index.jpg")
            index++
        }
        return file
    }

    /** 在后台写完再移入图片目录，复制时保留原始格式、方向和全部像素。 */
    fun importBillPhoto(context: Context, uri: Uri, standardQuality: Boolean): File {
        val dir = photoDir(context)
        val temp = File.createTempFile("bill_", ".tmp", dir.parentFile)
        try {
            if (standardQuality) {
                val request = Glide.with(context).asBitmap().load(uri)
                    .downsample(DownsampleStrategy.AT_MOST).submit(2048, 2048)
                try {
                    val bitmap = request.get()
                    temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it)) }
                } finally {
                    Glide.with(context).clear(request)
                }
            } else {
                checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    temp.outputStream().use { output -> check(input.copyTo(output) > 0L) }
                }
            }
            val mime = checkNotNull(imageType(temp))
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"
            val file = File(dir, "${temp.nameWithoutExtension}.$ext")
            check(temp.renameTo(file))
            return file
        } finally {
            temp.delete()
        }
    }

    fun imageType(file: File): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outMimeType?.takeIf { bounds.outWidth > 0 && bounds.outHeight > 0 }
    }

    /** 列表、编辑页和大图共用同一组图片，兼容只写过 photo 的旧账单。 */
    fun readDetail(detail: DetailEntity): List<String> =
        read(detail.img).ifEmpty { read(detail.photo) }

    /** 解析 DetailEntity.img。 */
    fun read(img: String?): MutableList<String> {
        val text = img?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return mutableListOf()
        return try {
            when {
                text.startsWith("[") -> {
                    val array = gson.fromJson(text, Array<String>::class.java)
                    array?.filter { it.isNotBlank() }?.toMutableList() ?: mutableListOf()
                }
                text.startsWith("{") -> {
                    val obj = JsonParser.parseString(text).asJsonObject
                    val array = sequenceOf("s", "f1845s")
                        .mapNotNull { key -> obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray }
                        .firstOrNull()
                        ?: obj.entrySet().firstOrNull { it.value.isJsonArray }?.value?.asJsonArray
                        ?: return mutableListOf()
                    array.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
                        .filter { it.isNotBlank() }
                        .toMutableList()
                }
                else -> mutableListOf(text)
            }
        } catch (ignored: Exception) {
            mutableListOf()
        }
    }

    /** 序列化为 DetailEntity.img；空列表返回 null（与原版清空图片一致）。 */
    fun encode(images: List<String>): String? {
        val list = images.filter { it.isNotBlank() }
        return if (list.isEmpty()) null else gson.toJson(PhotoModel(list))
    }

    /** 把数据库里的图片项解析成 Glide 可加载的模型：File / Uri / URL 字符串。 */
    fun resolve(context: Context, entry: String): Any? {
        if (entry.isBlank()) return null
        if (entry.startsWith("http://", true) || entry.startsWith("https://", true)) return entry
        if (entry.startsWith("content://") || entry.startsWith("file://")) return Uri.parse(entry)
        val direct = File(entry)
        return if (direct.isAbsolute) direct else File(photoDir(context), entry)
    }

    /** 把图片列表写回明细（detailId <= 0 或未变化时直接返回）。 */
    suspend fun saveDetail(context: Context, detailId: Long, images: List<String>): Boolean {
        if (detailId <= 0L) return false
        val db = AppDatabase.get(context)
        val encoded = encode(images)
        return db.withTransaction {
            val detail = db.detailDao().findById(detailId) ?: return@withTransaction false
            if (detail.img == encoded && detail.photo == null) return@withTransaction false
            detail.img = encoded
            detail.photo = null
            detail.lastUpdateTime = System.currentTimeMillis()
            db.detailDao().update(detail)
            true
        }
    }

    /** 分享前把图片复制到 cache 目录（FileProvider 已覆盖 cache 根目录）。 */
    fun cacheCopy(context: Context, entry: String): File? {
        val model = resolve(context, entry) ?: return null
        val mime = when (model) {
            is File -> imageType(model)
            is Uri -> runCatching { context.contentResolver.getType(model) }.getOrNull()
            else -> null
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
        val target = File(context.cacheDir, "misc_share_${System.currentTimeMillis()}.$ext")
        return try {
            val input = when (model) {
                is File -> FileInputStream(model)
                is Uri -> context.contentResolver.openInputStream(model)
                else -> null
            } ?: return null
            input.use { source ->
                target.outputStream().use { output -> source.copyTo(output) }
            }
            target
        } catch (ignored: Exception) {
            target.delete()
            null
        }
    }
}
