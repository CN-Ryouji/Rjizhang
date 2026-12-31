package com.oentap.ledger.misc

import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.showLedgerPicker
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import com.bumptech.glide.Glide
import com.oentap.ledger.R
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.DetailPhotoActivityBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 明细图片查看（原版 detail/DetailPhotoActivity，布局 detail_photo_activity.xml）。
 *
 * - PhotoViewPager 左右滑动 + 大图双指/双击缩放（PhotoZoomView）；
 * - 可编辑时右上菜单：添加完整图片、删除当前图片、分享；
 * - 多图时可打开图片管理面板切换和排序；
 * - 列表直接打开时写回数据库，记账页打开时将图片列表返回给草稿。
 *
 * 与原版一致的行为：
 * - 「自动删除相册原图」（image_auto_delete）由 PhotoPickHelper 统一实现（选图/拍照后询问删除源文件）；
 * - 删除图片只从列表移除、不删除磁盘文件（避免误删用户相册/文件）。
 */
class DetailPhotoActivity : GlassViewActivity() {
    override val expandableTitle = false

    private lateinit var binding: DetailPhotoActivityBinding

    private val images = mutableListOf<String>()
    private var detailId = 0L
    private var editable = true
    private var initialIndex = 0
    private var started = false
    private var lastSaved: String? = null
    private var currentPhoto by mutableIntStateOf(0)
    private var photoCount by mutableIntStateOf(0)

    private lateinit var pagerAdapter: PhotoPagerAdapter
    private lateinit var picker: PhotoPickHelper

    override fun initContentView() {
        binding = DetailPhotoActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        // 原版 Manifest label = setting_item_show_image（图片）
        pageTitle = getString(R.string.setting_item_show_image)
        detailId = intent.getLongExtra(EXTRA_DETAIL_ID, 0L)
        editable = intent.getBooleanExtra(EXTRA_EDITABLE, true)
        initialIndex = savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0)
        // 必须在 Activity STARTED 之前注册 ActivityResultLauncher，故放在 initView 里创建
        picker = PhotoPickHelper.create(
            this,
            billPhoto = true,
            onPicked = { path -> if (!path.isNullOrEmpty()) addImage(path) },
            onError = { res -> toast(getString(res)) }
        )
        val initialImages = savedInstanceState?.getStringArrayList(EXTRA_IMAGES)
            ?: intent.getStringArrayListExtra(EXTRA_IMAGES)
        if (!initialImages.isNullOrEmpty()) {
            images.addAll(initialImages)
            setup()
        } else if (detailId > 0L) {
            lifecycleScope.launch {
                val detail = AppDatabase.get(this@DetailPhotoActivity).detailDao().findById(detailId)
                if (detail != null) images.addAll(DetailPhotoStore.readDetail(detail))
                setup()
            }
        } else {
            finish()
        }
    }

    private fun setup() {
        if (started || isFinishingOrDestroyed()) return
        started = true
        if (images.isEmpty()) {
            finish()
            return
        }
        lastSaved = DetailPhotoStore.encode(images)

        if (editable) {
            topActions = {
                PageAction(R.drawable.ot_add, getString(R.string.action_add), picker::showDetailPhotoPicker)
                PageAction(R.drawable.ot_trash, getString(R.string.action_delete), ::confirmDelete)
                PageAction(R.drawable.ic_action_share, getString(R.string.base_action_share), ::showShareDialog)
            }
        }

        pagerAdapter = PhotoPagerAdapter()
        binding.viewpager.adapter = pagerAdapter
        binding.viewpager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                updateIndicator()
            }
        })
        binding.viewpager.currentItem = initialIndex.coerceIn(0, images.lastIndex)
        binding.photoBar.ledgerContent {
            Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp)) {
                Text("$currentPhoto / $photoCount", Modifier.align(Alignment.Center),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                Row(Modifier.align(Alignment.CenterEnd)) {
                    PageAction(R.drawable.ot_album, getString(R.string.detail_manage_photos), ::showSortDialog)
                }
            }
        }
        updateIndicator()
    }

    /**
     * 原版 detail/q0.java ImageAdapter 单击：隐藏/显示顶栏、页码和图片管理；隐藏时根布局转黑
     * （对应原版 appBarLayout 的 slide_out_to_top 与根布局 setBackgroundColor(MEASURED_STATE_MASK)）。
     */
    private fun toggleChrome() {
        val hide = pageTopBarVisible
        pageTopBarVisible = !hide
        updateIndicator()
        binding.root.setBackgroundColor(if (hide) Color.BLACK else Color.TRANSPARENT)
    }

    // ===== 图片操作 =====

    private fun addImage(path: String) {
        images.add(path)
        pagerAdapter.notifyDataSetChanged()
        binding.viewpager.setCurrentItem(images.lastIndex, true)
        updateIndicator()
        saveIfNeeded()
    }

    private fun confirmDelete() {
        if (images.isEmpty()) return
        showLedgerMessage(getText(R.string.action_delete), getText(R.string.detail_photo_delete)) { deleteCurrent() }
    }

    private fun deleteCurrent() {
        val index = binding.viewpager.currentItem
        if (index !in images.indices) return
        images.removeAt(index)
        pagerAdapter.notifyDataSetChanged()
        if (images.isEmpty()) {
            saveIfNeeded()
            finish()
            return
        }
        binding.viewpager.setCurrentItem(index.coerceAtMost(images.lastIndex), false)
        updateIndicator()
        saveIfNeeded()
    }

    /** 原版 DetailPhotoActivity.showShareDialog + arrays detail_photo_share：分享 / 保存至相册。 */
    private fun showShareDialog() {
        val items = resources.getStringArray(R.array.detail_photo_share)
        chooseOne("图片操作", items.toList(), -1) { which ->
            if (which == 0) {
                shareCurrent()
            } else {
                saveCurrentToAlbum()
            }
        }
    }

    /**
     * 原版 f0.java case10 的 else 分支：非 http 图片走 MediaStore 存相册。
     * 本地图片文件直接复制进相册；http 图片先下载再存（本工程封面/明细图都是本地文件，
     * http 分支复用同一条 File 路径，下载失败按保存失败提示）。
     */
    private fun saveCurrentToAlbum() {
        val entry = images.getOrNull(binding.viewpager.currentItem) ?: return
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { DetailPhotoStore.cacheCopy(applicationContext, entry) }
            if (file == null) {
                toast(getString(R.string.detail_photo_alarm_error))
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                try {
                    runCatching { saveToGallery(file) }.getOrNull()
                } finally {
                    file.delete()
                }
            }
            // 原版保存成功无专门文案（走 Toaster 的通用提示），这里复用既有「保存成功」
            toast(
                if (saved != null) getString(R.string.save_success)
                else getString(R.string.detail_photo_save_camera_fail, "")
            )
        }
    }

    /** 把图片文件写进系统相册（Pictures/一点记），返回相册里的 uri。 */
    private fun saveToGallery(file: java.io.File): android.net.Uri? {
        val resolver = contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, DetailPhotoStore.imageType(file) ?: "image/jpeg")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(
                    android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/" + getString(R.string.app_name)
                )
            }
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { output ->
                file.inputStream().use { input -> check(input.copyTo(output) == file.length()) }
            }
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun shareCurrent() {
        val entry = images.getOrNull(binding.viewpager.currentItem) ?: return
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { DetailPhotoStore.cacheCopy(applicationContext, entry) }
            shareFile(file)
        }
    }

    private fun shareFile(file: java.io.File?) {
        if (file == null) {
            toast(getString(R.string.detail_photo_alarm_error))
            return
        }
        val authority = packageName + ".fileprovider"
        val uri = try {
            FileProvider.getUriForFile(this, authority, file)
        } catch (e: Exception) {
            toast(getString(R.string.detail_photo_alarm_error))
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.base_action_share)))
        } catch (e: Exception) {
            toast(getString(R.string.detail_photo_alarm_error))
        }
    }

    private fun updateIndicator() {
        if (!::pagerAdapter.isInitialized) return
        currentPhoto = binding.viewpager.currentItem + 1
        photoCount = images.size
        binding.photoBar.visibility = if (pageTopBarVisible && photoCount > 1) View.VISIBLE else View.GONE
    }

    /** 变更立即写回 DetailEntity.img（detailId<=0 表示只是预览/由调用方接收结果）。 */
    private fun saveIfNeeded() {
        if (!started || !editable || detailId <= 0L) return
        val snapshot = images.toList()
        val encoded = DetailPhotoStore.encode(snapshot)
        if (encoded == lastSaved) return
        lastSaved = encoded
        val context = applicationContext
        // 从主线程依次提交 Room 事务，快速增删或排序时按操作顺序写回。
        lifecycleScope.launch(NonCancellable) {
            DetailPhotoStore.saveDetail(context, detailId, snapshot)
        }
    }

    // ===== 排序弹窗 =====

    private fun showSortDialog() {
        if (images.isEmpty()) return
        showLedgerPicker { close ->
            PickerPanel(getString(R.string.detail_manage_photos), close, getString(R.string.action_finish)) {
                if (editable) Text(getString(R.string.detail_photo_dialog_tip),
                    modifier = Modifier.padding(start = 4.dp, bottom = 12.dp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                AndroidView(factory = { photoGrid(it, close) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    private fun photoGrid(context: Context, close: () -> Unit): RecyclerView {
        val grid = RecyclerView(context)
        val sortAdapter = SortAdapter { index ->
            binding.viewpager.setCurrentItem(index.coerceIn(0, images.lastIndex), false)
            close()
        }
        grid.layoutManager = GridLayoutManager(context, 4)
        grid.adapter = sortAdapter
        if (!editable) return grid

        val callback = object : ItemTouchHelper.Callback() {
            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION || position !in images.indices) return 0
                return makeMovementFlags(
                    ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
                    0
                )
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from !in images.indices || to !in images.indices || from == to) return false
                images.add(to, images.removeAt(from))
                sortAdapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun isLongPressDragEnabled(): Boolean = true

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                pagerAdapter.notifyDataSetChanged()
                updateIndicator()
                saveIfNeeded()
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(grid)
        return grid
    }

    // ===== 生命周期 =====

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (started) {
            outState.putInt(EXTRA_INDEX, binding.viewpager.currentItem)
            outState.putStringArrayList(EXTRA_IMAGES, ArrayList(images))
        }
    }

    override fun onPause() {
        saveIfNeeded()
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        saveIfNeeded()
        if (detailId <= 0L && started) {
            setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_RESULT, ArrayList(images)))
        }
        super.finish()
        overridePendingTransition(0, R.anim.photo_out)
    }

    private fun toast(message: CharSequence) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ===== 大图适配器 =====

    private inner class PhotoPagerAdapter : PagerAdapter() {

        override fun getCount(): Int = images.size

        override fun isViewFromObject(view: View, obj: Any): Boolean = view === obj

        override fun instantiateItem(container: ViewGroup, position: Int): Any {
            val view = PhotoZoomView(container.context)
            view.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            // 原版 detail/q0.java 单击切换沉浸、detail/p0.java 长按弹分享
            view.onSingleTap = { toggleChrome() }
            view.onLongPress = { shareCurrent() }
            val entry = images.getOrNull(position)
            val model = if (entry == null) null else DetailPhotoStore.resolve(this@DetailPhotoActivity, entry)
            Glide.with(view)
                .load(model)
                .placeholder(R.drawable.ic_image_outline)
                .error(R.drawable.ic_image_outline)
                .into(view)
            container.addView(view)
            return view
        }

        override fun destroyItem(container: ViewGroup, position: Int, obj: Any) {
            container.removeView(obj as View)
        }

        override fun getItemPosition(obj: Any): Int = PagerAdapter.POSITION_NONE
    }

    private inner class SortAdapter(private val onItemClick: (Int) -> Unit) :
        RecyclerView.Adapter<SortHolder>() {

        override fun getItemCount(): Int = images.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SortHolder {
            val image = ImageView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            return SortHolder(image)
        }

        override fun onBindViewHolder(holder: SortHolder, position: Int) {
            val entry = images.getOrNull(position) ?: return
            Glide.with(holder.image)
                .load(DetailPhotoStore.resolve(this@DetailPhotoActivity, entry))
                .transform(com.bumptech.glide.load.resource.bitmap.CenterCrop(),
                    com.bumptech.glide.load.resource.bitmap.RoundedCorners(dp(12)))
                .placeholder(R.drawable.ic_image_outline)
                .error(R.drawable.ic_image_outline)
                .into(holder.image)
            holder.image.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) onItemClick(index)
            }
        }
    }

    private class SortHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    companion object {
        const val EXTRA_IMAGES = "init"
        const val EXTRA_INDEX = "init2"
        const val EXTRA_DETAIL_ID = "init3"
        const val EXTRA_EDITABLE = "init4"
        const val EXTRA_RESULT = "result"

        fun createIntent(
            context: Context,
            images: ArrayList<String>,
            index: Int,
            detailId: Long,
            editable: Boolean
        ): Intent = Intent(context, DetailPhotoActivity::class.java)
            .putStringArrayListExtra(EXTRA_IMAGES, images)
            .putExtra(EXTRA_INDEX, index)
            .putExtra(EXTRA_DETAIL_ID, detailId)
            .putExtra(EXTRA_EDITABLE, editable)

        /** 从明细的 img 字段直接打开（原版 DetailPhotoActivity.start）。 */
        fun start(
            context: Context,
            detail: DetailEntity,
            index: Int = 0,
            editable: Boolean = true,
            view: View? = null
        ) {
            val images = ArrayList(DetailPhotoStore.readDetail(detail))
            if (images.isEmpty()) return
            val intent = createIntent(context, images, index, detail.id, editable)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            }
            if (view != null && view.width > 0 && view.height > 0) {
                try {
                    val options = ActivityOptions.makeScaleUpAnimation(view, 0, 0, view.width, view.height)
                    context.startActivity(intent, options.toBundle())
                    return
                } catch (ignored: Exception) {
                    // 动画参数异常时退回普通启动
                }
            }
            context.startActivity(intent)
        }

        /** 只有明细 id 时打开（图片在页面内异步读取）。 */
        fun startByDetail(context: Context, detailId: Long, index: Int = 0, editable: Boolean = true) {
            val intent = Intent(context, DetailPhotoActivity::class.java)
                .putExtra(EXTRA_DETAIL_ID, detailId)
                .putExtra(EXTRA_INDEX, index)
                .putExtra(EXTRA_EDITABLE, editable)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
