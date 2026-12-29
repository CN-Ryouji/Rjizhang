package com.oentap.ledger.manage

import com.oentap.ledger.ui.ledgerFormActions
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.PickerConfirm
import com.oentap.ledger.ui.showLedgerPicker
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.layout.*
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.util.CategoryIconBinder
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.MemberEntity
import com.oentap.ledger.databinding.MemberEditActivityBinding
import com.oentap.ledger.misc.PhotoPickHelper
import kotlinx.coroutines.launch

/**
 * 角色编辑（原版 setting.member.MemberEditActivity，布局 member_edit_activity.xml）：
 * 头像（9 个内置头像）+ 角色名称。
 */
class MemberEditActivity : XxSettingActivity() {

    private lateinit var binding: MemberEditActivityBinding

    private var bookId = 0L
    private var memberId = 0L
    private var iconKey = "m3"
    private lateinit var photoPicker: PhotoPickHelper

    override fun initContentView() {
        binding = MemberEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        memberId = intent.getLongExtra(EXTRA_MEMBER_ID, 0L)
        setActionBarTitle(if (memberId > 0L) R.string.detail_member_edit else R.string.detail_member_add_item)
        // 原版 MemberIconActivity:90-113 + book/a.java case26：头像支持「从相册中选择」，
        // 结果裁成 200x200 PNG 后把文件路径直接存进 MemberEntity.icon。
        photoPicker = PhotoPickHelper.create(this, square = true, onPicked = { path ->
            if (!path.isNullOrEmpty()) {
                iconKey = path
                bindIcon()
            }
        })
        binding.iconLayout.setOnClickListener { showIconPicker() }
        ledgerFormActions(if (memberId > 0L) "保存修改" else "添加角色", save = ::save)
        bindIcon()
        lifecycleScope.launch { load() }
    }

    private suspend fun load() {
        val db = AppDatabase.get(this)
        if (memberId > 0L) {
            db.memberDao().find(memberId)?.let { member ->
                binding.edtName.setText(member.name)
                if (!member.icon.isNullOrEmpty()) iconKey = member.icon!!
                bindIcon()
            }
        } else {
            val count = db.memberDao().all().count { it.bookId == bookId }
            iconKey = ManageIcons.MEMBER_KEYS[count % ManageIcons.MEMBER_KEYS.size]
            bindIcon()
            focusInput(binding.edtName)
        }
    }

    private fun bindIcon() {
        // 内置头像走 drawable，相册选择的自定义头像（路径）用 Glide 铺满
        CategoryIconBinder.bind(binding.imgIcon, iconKey, ManageIcons.memberRes(iconKey))
    }

    private fun showIconPicker() {
        showLedgerPicker { close ->
            PickerPanel(getString(R.string.detail_member_icon_title), close) {
                val colors = MiuixTheme.colorScheme
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .background(colors.surfaceContainer, RoundedCornerShape(20.dp)).padding(8.dp)) {
                    ManageIcons.MEMBER_KEYS.chunked(3).forEach { keys ->
                        Row(Modifier.fillMaxWidth()) {
                            keys.forEach { key ->
                                val selected = iconKey == key
                                val fill = if (selected) colors.primary.copy(.15f) else colors.surfaceContainer
                                Box(Modifier.weight(1f).padding(4.dp).clip(RoundedCornerShape(16.dp))
                                    .background(fill).clickable {
                                        iconKey = key
                                        bindIcon()
                                        close()
                                    }.padding(10.dp), contentAlignment = Alignment.Center) {
                                    AndroidView(factory = { ImageView(it).apply {
                                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                                        setImageResource(ManageIcons.memberRes(key))
                                        contentDescription = "角色头像 " + key.drop(1)
                                    } }, modifier = Modifier.size(54.dp))
                                }
                            }
                        }
                    }
                }
                PickerConfirm("从相册选择") { close(); photoPicker.pickFromGallery() }
            }
        }
    }

    private fun save() {
        val name = binding.edtName.text.toString().trim()
        if (name.isEmpty()) {
            toast(this, getString(R.string.detail_member_add_hint))
            return
        }
        lifecycleScope.launch {
            val db = AppDatabase.get(this@MemberEditActivity)
            val all = db.memberDao().all()
            if (all.any { it.name == name && it.id != memberId && (it.bookId == bookId || it.bookId == 0L) }) {
                toast(this@MemberEditActivity, getString(R.string.detail_member_add_error_name))
                return@launch
            }
            val entity = if (memberId > 0L) db.memberDao().find(memberId) ?: MemberEntity() else MemberEntity()
            entity.bookId = if (entity.bookId > 0L) entity.bookId else bookId
            entity.name = name
            entity.icon = iconKey
            if (memberId > 0L) {
                db.memberDao().update(entity)
            } else {
                val siblings = all.filter { it.bookId == bookId }
                entity.order = (siblings.maxOfOrNull { it.order } ?: -1L) + 1L
                entity.isDefault = siblings.isEmpty()
                db.memberDao().insert(entity)
            }
            finish()
        }
    }

    companion object {
        internal const val EXTRA_MEMBER_ID = "member_id"
        internal const val EXTRA_BOOK_ID = "book_id"

        fun getIntentForCreate(context: Context, bookId: Long): Intent =
            Intent(context, MemberEditActivity::class.java).putExtra(EXTRA_BOOK_ID, bookId)

        fun getIntentForEdit(context: Context, memberId: Long, bookId: Long): Intent =
            Intent(context, MemberEditActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_MEMBER_ID, memberId)
    }
}
