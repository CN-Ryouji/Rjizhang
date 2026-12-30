package com.oentap.ledger.startup

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.DefaultData
import com.oentap.ledger.main.MainActivity
import com.oentap.ledger.setting.GestureLockActivity
import com.oentap.ledger.setting.LockStore
import com.oentap.ledger.setting.PasswordActivity
import com.oentap.ledger.setting.PrivacySettingActivity
import com.oentap.ledger.transfer.import.repairImportedAccounts
import kotlinx.coroutines.launch

/** 启动页：初始化默认数据 / 当前账本，按需解锁，然后进入主框架。 */
class StartupActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.oentap.ledger.core.util.FontScaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(com.oentap.ledger.R.layout.startup_activity)

        lifecycleScope.launch {
            // 初始化默认数据（幂等，不会重复插入）
            runCatching {
                val db = AppDatabase.get(applicationContext)
                DefaultData.initIfNeeded(db)
                val settings = Settings.get(applicationContext)
                // 内置币种表：原版由接口下发，首次安装直接落库，保证账本本位币/币种管理有数据
                com.oentap.ledger.misc.CurrencySupport.ensureSeed(db, settings)
                // 原版只在「读到旧版本号且 < 3400」的升级路径里迁移一批气泡标记
                // （StartupActivity.java:145-160，被 initConfigAsync 的 intValue > 0 包住）；
                // 全新安装什么都不写，所以首装有气泡。本工程没有历史版本号可读，
                // 迁移无从谈起，直接不做 —— 各气泡由自己的页面在首次展示/首次点击时置位，
                // 见 docs/audit/setting_gaps.md P0-8。
                if (settings.currentBookId == 0L) {
                    settings.currentBookId = db.accountBookDao().all().firstOrNull()?.id ?: 1L
                }
            }
            runCatching { repairImportedAccounts(AppDatabase.get(applicationContext)) }
            // 周期记账到期补齐（幂等，静默失败）
            runCatching { com.oentap.ledger.budget.cycle.CycleScheduler.executeAsync(applicationContext) }
            runCatching { com.oentap.ledger.detail.extra.CycleExtraScheduler.executeAsync(applicationContext) }
            runCatching { com.oentap.ledger.transfer.TransferEntry.setupAutoBackup(applicationContext) }
            // 原版启动升级 case23：已固定的「记一笔」快捷方式刷新 intent/图标（setting/recycle/j.java:710-722）
            runCatching { com.oentap.ledger.core.AppShortcuts.refreshPinned(applicationContext) }
            startLockOrMain()
        }
    }

    private fun startLockOrMain() {
        if (!PrivacySettingActivity.needsUnlock(this)) {
            goMain()
            return
        }
        if (LockStore.hasPassword(this)) {
            PasswordActivity.startVerify(this, REQ_UNLOCK)
        } else {
            startActivityForResult(
                Intent(this, GestureLockActivity::class.java)
                    .putExtra(GestureLockActivity.EXTRA_MODE, GestureLockActivity.MODE_VERIFY),
                REQ_UNLOCK
            )
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_UNLOCK) {
            if (resultCode == Activity.RESULT_OK) goMain() else finish()
        }
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        val backup = intent.data
        if (intent.action == Intent.ACTION_VIEW && intent.type == "application/x-lch" && backup?.scheme == "content") {
            com.oentap.ledger.transfer.lch.LchImportActivity.start(this, backup)
        }
        finish()
    }

    private companion object {
        const val REQ_UNLOCK = 1001
    }
}
