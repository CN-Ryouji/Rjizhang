package com.oentap.ledger.transfer.lch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.appwidget.AppWidget
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.MemberNamesCache
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.main.MainActivity
import com.oentap.ledger.transfer.ExportImportActivity
import com.oentap.ledger.transfer.backup.LocalBackupStore
import com.oentap.ledger.transfer.import.TableReader
import com.oentap.ledger.ui.GlassPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

class LchImportActivity : GlassPage() {
    private var uri: Uri? = null
    private var name by mutableStateOf("")
    private var preview by mutableStateOf<LchPreview?>(null)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var encrypted by mutableStateOf(false)
    private var enterPassword by mutableStateOf(false)
    private var photoSource by mutableStateOf<LchPhotoSource?>(null)
    private var photoScan by mutableStateOf<LchPhotoScan?>(null)
    private var photoScanning by mutableStateOf(false)
    private var photoError by mutableStateOf<String?>(null)
    private val password = TextFieldState()
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) select(picked)
    }
    private val photoFolderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
            if (picked != null) choosePhotoSource(LchPhotoSource.Folder(picked))
        }
    private val photoArchivePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked != null) {
                val displayName = TableReader.displayName(this, picked, "账单图片.zip")
                if (!displayName.endsWith(".zip", ignoreCase = true)) {
                    photoError = "请选择 .zip 格式的图片压缩包。"
                } else {
                    choosePhotoSource(LchPhotoSource.Archive(picked, displayName))
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photoSource = restorePhotoSource(savedInstanceState)
        val selected = savedInstanceState?.getString("uri")?.let { Uri.parse(it) } ?: intent.data
        if (selected != null) {
            select(selected)
        } else {
            name = intent.getStringExtra(LOCAL).orEmpty()
            if (name.isNotBlank()) submit(null)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("uri", uri?.toString())
        when (val source = photoSource) {
            is LchPhotoSource.Folder -> {
                outState.putString("photoKind", "folder")
                outState.putString("photoUri", source.treeUri.toString())
            }
            is LchPhotoSource.Archive -> {
                outState.putString("photoKind", "archive")
                outState.putString("photoUri", source.uri.toString())
                outState.putString("photoName", source.name)
            }
            null -> Unit
        }
        super.onSaveInstanceState(outState)
    }

    private fun restorePhotoSource(state: Bundle?): LchPhotoSource? {
        if (state == null) return null
        val raw = state.getString("photoUri") ?: return null
        val selected = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        return when (state.getString("photoKind")) {
            "folder" -> LchPhotoSource.Folder(selected)
            "archive" -> LchPhotoSource.Archive(selected, state.getString("photoName").orEmpty())
            else -> null
        }
    }

    private fun choosePhotoSource(source: LchPhotoSource) {
        val selected = when (source) {
            is LchPhotoSource.Folder -> source.treeUri
            is LchPhotoSource.Archive -> source.uri
        }
        try {
            contentResolver.takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        photoError = null
        photoScan = null
        photoSource = source
    }

    private fun select(picked: Uri) {
        password.edit { replace(0, length, "") }
        preview = null
        encrypted = false
        enterPassword = false
        error = null
        photoScan = null
        photoError = null
        uri = picked
        name = if (picked.scheme == "content") TableReader.displayName(this, picked, "备份.lch") else ""
        if (!name.endsWith(".lch", true)) {
            uri = null
            name = ""
            error = "请选择 .lch 备份文件。"
        } else {
            submit(null)
        }
    }

    @Composable
    override fun Content() {
        val data = preview
        val colors = MiuixTheme.colorScheme
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
        LaunchedEffect(data?.fingerprint, photoSource) {
            val current = data
            val source = photoSource
            if (current == null || source == null || current.localPhotoNames.isEmpty()) {
                photoScan = null
                photoScanning = false
                return@LaunchedEffect
            }
            photoScan = null
            photoScanning = true
            try {
                photoScan = withContext(Dispatchers.IO) {
                    LchPhotoScanner.scan(this@LchImportActivity, source, current.localPhotoNames)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                photoError = "读取所选图片失败，请重新选择。"
            } finally {
                photoScanning = false
            }
        }
        Page(getString(com.oentap.ledger.R.string.import_lch)) {
            item {
                Card(Modifier.padding(12.dp)) {
                    ArrowPreference(title = if (name.isBlank()) "选择备份文件" else "重新选择文件",
                        summary = name.ifBlank { "从本机或云盘选取 .lch 文件" }, enabled = !busy,
                        onClick = { picker.launch(arrayOf("*/*")) })
                    if (enterPassword && data == null) {
                        Column(Modifier.padding(16.dp)) {
                            Text("备份密码", fontSize = 17.sp)
                            BasicSecureTextField(state = password, enabled = !busy,
                                textObfuscationMode = TextObfuscationMode.Hidden,
                                textStyle = TextStyle(fontSize = 17.sp, color = colors.onSurface),
                                cursorBrush = SolidColor(colors.primary),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                                    .background(colors.surface, RoundedCornerShape(14.dp)).padding(16.dp)
                                    .semantics { contentDescription = "备份密码" })
                            Text("仅当备份使用了其他密码时需要填写。",
                                modifier = Modifier.padding(top = 8.dp),
                                color = colors.onSurfaceVariantSummary, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (data != null) {
                item {
                    SmallTitle("将导入 "+ data.books.size + " 个账本，共 " + data.count + " 笔")
                    Card(group) {
                        for ((id, rows) in data.books) {
                            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(data.name(id), Modifier.weight(1f))
                                Text(rows.size.toString() + " 笔", color = colors.primary)
                            }
                        }
                    }
                    if (data.deleted > 0) Text("已跳过回收站中的 " + data.deleted + " 笔记录", group.padding(6.dp))
                }
            }
            if (data != null && data.photoReferences.isNotEmpty()) {
                item {
                    SmallTitle("账单图片")
                    Card(group) {
                        if (data.localPhotoNames.isNotEmpty()) {
                            val selected = photoSource
                            ArrowPreference(
                                title = if (selected is LchPhotoSource.Folder) "重新选择图片文件夹" else "选择账单图片文件夹",
                                summary = when (selected) {
                                    is LchPhotoSource.Folder -> "已选择文件夹，点击可重新选择"
                                    is LchPhotoSource.Archive -> "当前使用压缩包：" + selected.name + "（点击可改用文件夹）"
                                    null -> "选择小星记账原备份旁的「账单图片」文件夹"
                                },
                                enabled = !busy && !photoScanning,
                                onClick = { photoFolderPicker.launch(null) }
                            )
                            TextButton(
                                text = if (selected is LchPhotoSource.Archive) "重新选择图片压缩包（.zip）" else "选择图片压缩包（.zip）",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && !photoScanning,
                                onClick = {
                                    photoArchivePicker.launch(arrayOf(
                                        "application/zip", "application/x-zip-compressed", "application/octet-stream"
                                    ))
                                }
                            )
                            Text(
                                photoStatus(data),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                                color = if (photoError != null ||
                                    photoScan?.let { !it.readable || it.matched.isEmpty() } == true) {
                                    colors.error
                                } else {
                                    colors.onSurfaceVariantSummary
                                },
                                fontSize = 13.sp
                            )
                        }
                        if (data.remotePhotoCount > 0) {
                            Text(
                                if (data.localPhotoNames.isEmpty()) {
                                    "包含 " + data.remotePhotoCount + " 张网络图片链接，导入时会直接保留。"
                                } else {
                                    "另有 " + data.remotePhotoCount + " 张网络图片链接会直接保留。"
                                },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                                color = colors.onSurfaceVariantSummary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
            item {
                if (data != null) {
                    Text(if (data.localPhotoNames.isNotEmpty()) {
                        "空的默认账本和默认现金账户会优先复用，其余账本按原账本新增并保留已有账本。" +
                            "账单图片可由上方选择的图片文件夹或压缩包恢复；短信、预算和周期规则需另行迁移。"
                    } else {
                        "空的默认账本和默认现金账户会优先复用，其余账本按原账本新增并保留已有账本。" +
                            "短信、预算和周期规则需另行迁移。"
                    },
                        group.padding(horizontal = 8.dp), color = colors.onSurfaceVariantSummary, fontSize = 14.sp)
                }
                error?.let { Text(it, group.padding(horizontal = 8.dp),
                    color = if (encrypted && !enterPassword) colors.onSurfaceVariantSummary else colors.error) }
                if (encrypted && data == null && !busy) {
                    TextButton(text = "改用小星记账 .xls 导入", modifier = group.fillMaxWidth(),
                        colors = if (enterPassword) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            startActivity(Intent(this@LchImportActivity, ExportImportActivity::class.java)
                                .putExtra(ExportImportActivity.EXTRA_XLS, true))
                            finish()
                        })
                    if (!enterPassword) {
                        TextButton(text = "我有备份密码", modifier = group.fillMaxWidth(), onClick = {
                            error = null
                            enterPassword = true
                        })
                    }
                }
                if (name.isNotBlank() && (busy || data != null || !encrypted || enterPassword)) {
                    TextButton(text = when {
                        photoScanning && data != null -> "正在匹配图片…"
                        busy && data != null -> "正在导入…"
                        busy -> "正在读取…"
                        data == null -> "读取并预览"
                        else -> "确认导入 " + data.count + " 笔"
                    }, modifier = group.fillMaxWidth(),
                        enabled = !busy && !photoScanning &&
                            (data != null || !enterPassword || password.text.isNotEmpty()),
                        colors = ButtonDefaults.textButtonColorsPrimary(), onClick = { submit(data) })
                }
            }
        }
    }

    private fun photoStatus(data: LchPreview): String {
        photoError?.let { return it }
        val source = photoSource
        if (source == null) {
            return "检测到 ${data.photoDetailCount} 笔带图片账单，共 ${data.localPhotoNames.size} 张本地图片。" +
                "小星记账 .lch 不含图片文件，请选择「账单图片」文件夹或未加密的 .zip 图片压缩包。"
        }
        if (photoScanning) return "正在匹配账单图片…"
        val scan = photoScan ?: return "正在准备…"
        val prefix = when (source) {
            is LchPhotoSource.Archive -> "压缩包：${source.name} · "
            is LchPhotoSource.Folder -> scan.displayName?.let { "文件夹：$it · " }.orEmpty()
        }
        val total = data.localPhotoNames.size
        return when {
            !scan.readable -> prefix + "无法读取所选内容，请重新选择。"
            scan.matched.isEmpty() -> prefix + "未找到匹配图片（0/$total）。"
            scan.missing.isEmpty() -> prefix + "已匹配全部 $total 张图片，确认导入时会复制到一点记。"
            else -> prefix + "已匹配 ${scan.matched.size}/$total 张，缺少 ${scan.missing.size} 张；缺少的图片不会显示。"
        }
    }

    private fun submit(data: LchPreview?) {
        if (busy || (data != null && photoScanning)) return
        busy = true
        error = null
        val selected = uri
        val fileName = name
        val selectedPhotos = if (data != null) photoScan else null
        val key = CharArray(password.text.length) { password.text[it] }
        password.edit { replace(0, length, "") }
        lifecycleScope.launch {
            try {
                val db = AppDatabase.get(applicationContext)
                if (data == null) {
                    preview = withContext(Dispatchers.IO) {
                        val stream = if (selected != null) contentResolver.openInputStream(selected)
                            else LocalBackupStore.openInput(applicationContext, fileName)
                        if (stream == null) throw ImportProblem("无法打开文件，请重新选择。")
                        val parsed = stream.use { LchArchive.read(cacheDir, it, key) }
                        LchImporter(db, parsed).ensureNew()
                        parsed
                    }
                } else {
                    val photoSink = LchPhotoImporter(applicationContext, selectedPhotos, data.fingerprint)
                    val result = withContext(Dispatchers.IO) { LchImporter(db, data, photoSink).save() }
                    Settings.get(this@LchImportActivity).currentBookId = result.bookId
                    MemberNamesCache.refreshAsync(applicationContext)
                    runCatching { AppWidget.refresh(applicationContext) }
                    val message = buildString {
                        append("已导入 ").append(result.details).append(" 笔账单")
                        if (result.photos > 0) append("，").append(result.photos).append(" 张图片")
                        if (result.missingPhotos > 0) {
                            if (selectedPhotos == null) {
                                if (photoSource != null) {
                                    append("，图片匹配失败（").append(result.missingPhotos).append(" 张未导入）")
                                } else {
                                    append("，未选择图片文件夹或压缩包（")
                                        .append(result.missingPhotos).append(" 张未导入）")
                                }
                            } else {
                                append("，缺少 ").append(result.missingPhotos).append(" 张图片")
                            }
                        }
                    }
                    Toast.makeText(this@LchImportActivity, message, Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@LchImportActivity, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_IMPORTED_BOOK, true))
                    finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportProblem) {
                if (e.encrypted) encrypted = true
                error = e.message
            } catch (e: Exception) {
                error = if (data == null) "读取备份失败，请检查文件和授权。" else "导入失败，请检查剩余存储空间。"
            } finally {
                key.fill(0.toChar())
                busy = false
            }
        }
    }

    companion object {
        private const val LOCAL = "localBackup"
        fun start(context: Context, uri: Uri? = null, local: String? = null) {
            val intent = Intent(context, LchImportActivity::class.java).apply {
                if (uri != null) {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (local != null) putExtra(LOCAL, local)
            }
            context.startActivity(intent)
        }
    }
}
