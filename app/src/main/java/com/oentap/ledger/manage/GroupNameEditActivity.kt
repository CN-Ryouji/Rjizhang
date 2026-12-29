package com.oentap.ledger.manage

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.databinding.TagGroupEditActivityBinding
import kotlinx.coroutines.launch

/**
 * 分组名称编辑页（标签分组 / 商家分组共用，布局 tag_group_edit_activity.xml）。
 * 子类只负责「读名字 / 校验重名 / 落库」三件事。
 */
abstract class GroupNameEditActivity : XxActivity() {

    private lateinit var binding: TagGroupEditActivityBinding

    protected var bookId = 0L
    protected var groupId = 0L

    protected abstract val createTitleRes: Int
    protected abstract val editTitleRes: Int

    protected abstract suspend fun loadName(groupId: Long): String?

    protected abstract suspend fun isNameDuplicated(groupId: Long, name: String): Boolean

    protected abstract suspend fun persist(groupId: Long, name: String)

    override fun initContentView() {
        binding = TagGroupEditActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        groupId = intent.getLongExtra(EXTRA_GROUP_ID, 0L)
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L).takeIf { it > 0 } ?: manageBookId(this)
        toolbar.title = getString(if (groupId > 0L) editTitleRes else createTitleRes)
        binding.btnSave.setOnClickListener { save() }
        lifecycleScope.launch {
            if (groupId > 0L) binding.edtName.setText(loadName(groupId) ?: "")
            else focusInput(binding.edtName)
        }
    }

    /** 原版 BaseEditActivity.onCreateOptionsMenu：右上角保存菜单 common_action_menu_save。 */
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.common_action_menu_save, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_save) {
            save()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun save() {
        val name = binding.edtName.text.toString().trim()
        if (name.isEmpty()) {
            toast(this, getString(R.string.detail_tag_group_add_msg))
            return
        }
        lifecycleScope.launch {
            if (isNameDuplicated(groupId, name)) {
                toast(this@GroupNameEditActivity, getString(R.string.detail_tag_group_add_error_name))
                return@launch
            }
            persist(groupId, name)
            finish()
        }
    }

    companion object {
        internal const val EXTRA_GROUP_ID = "group_id"
        internal const val EXTRA_BOOK_ID = "book_id"
    }
}
