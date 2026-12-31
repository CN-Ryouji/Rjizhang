package com.oentap.ledger.auto

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.accessibility.selecttospeak.SelectToSpeakService
import com.oentap.ledger.R
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.ui.showLedgerMessage

/**
 * 自动记账的对外入口与权限工具（原版 setting/auto/AutoSettingActivity 的静态方法）。
 *
 * 免费版没有会员校验，[canUse] 恒为 true；原版的 VIP 拦截整段不移植。
 */
object AutoStarter {

    /** 打开自动记账设置页。 */
    fun start(context: Context) {
        val intent = Intent(context, AutoSettingActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** 打开草稿箱。 */
    fun startDraft(context: Context) {
        val intent = Intent(context, AutoDraftActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** 自动记账是否已打开（设置开关）。 */
    fun isEnabled(context: Context): Boolean = AutoSettings.get(context).enabled

    /** 无障碍服务是否正在运行（系统已启用）。 */
    fun isAccessibilityServiceOn(context: Context): Boolean {
        return try {
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val target = componentName(context)
            manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { info ->
                    val service = info.resolveInfo?.serviceInfo ?: return@any false
                    service.packageName == target.packageName && service.name == target.className
                }
        } catch (e: Exception) {
            false
        }
    }

    /** 免费版不做会员限制（原版 AutoSettingActivity.canUse）。 */
    fun canUse(context: Context): Boolean = true

    /** 跳系统「无障碍」设置。 */
    fun openAccessibilitySettings(context: Context) {
        go(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /** 跳本应用的「无障碍」详情页（部分 ROM 支持，失败回落到列表）。 */
    fun openAccessibilityDetail(context: Context) {
        val intent = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
        intent.data = Uri.parse("package:" + context.packageName)
        if (!go(context, intent)) openAccessibilitySettings(context)
    }

    /** 无法取得授权状态时，确认面板仍可走应用内确认页。 */
    fun hasOverlayPermission(context: Context): Boolean = try {
        Settings.canDrawOverlays(context)
    } catch (e: Exception) {
        false
    }

    private fun hasNotificationAccess(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            context.getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(
                ComponentName(context, AutoNotificationListener::class.java)
            ) == true
        } else {
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        }
    } catch (e: Exception) {
        false
    }

    internal fun needsNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    internal fun permissions(context: Context): AutoPermissionState {
        val settings = AutoSettings.get(context)
        return AutoPermissionState(
            hasSources = settings.sourceConfig().packages().isNotEmpty(),
            accessibility = isAccessibilityServiceOn(context),
            confirmPanel = settings.confirmPanel,
            overlay = hasOverlayPermission(context),
            notificationAccess = hasNotificationAccess(context),
            notifications = !needsNotificationPermission(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()
        )
    }

    /** 跳「显示在其他应用上层」授权页。 */
    fun openOverlaySettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        intent.data = Uri.parse("package:" + context.packageName)
        if (!go(context, intent)) {
            go(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:" + context.packageName)
            })
        }
    }

    /** 跳「通知使用权」设置（通知监听服务）。 */
    fun openNotificationListenerSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val listener = ComponentName(context, AutoNotificationListener::class.java)
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
            if (go(context, detail)) return
        }
        if (!go(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) {
            go(context, Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** 跳本应用通知设置。 */
    fun openAppNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (!go(context, intent)) {
            go(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:" + context.packageName)
            })
        }
    }

    /** 仅在启动时提醒影响页面识别的无障碍服务；可选权限由用户在自动记账页管理。 */
    fun checkOnLaunch(activity: Activity) {
        val settings = AutoSettings.get(activity)
        if (!settings.enabled || !settings.checkOnLaunch) return
        if (isAccessibilityServiceOn(activity)) return
        activity.showLedgerMessage("无障碍服务已关闭", "在无障碍设置中开启「R记账-自动记账」，即可继续识别账单页面。",
            activity.getText(R.string.auto_permission_auto_go), other = "不再提醒",
            onOther = { settings.checkOnLaunch = false }) { openAccessibilitySettings(activity) }
    }

    /** 打开其它模块的页面（目标页启动异常时记录日志而不崩溃）。 */
    fun open(context: Context, vararg candidates: String): Boolean {
        for (name in candidates) {
            if (name.isEmpty()) continue
            try {
                val intent = Intent().setClassName(context.packageName, name)
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                // 继续尝试下一个候选
            } catch (e: Exception) {
                // 启动失败，继续尝试
            }
        }
        android.util.Log.w("AutoStarter", "无法打开页面: ${candidates.joinToString()}")
        return false
    }

    fun toast(context: Context, message: CharSequence?) {
        if (message.isNullOrEmpty()) return
        try {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun go(context: Context, intent: Intent): Boolean {
        return try {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 服务启动/停止时刷新常驻通知与开关状态。 */
    fun onServiceStateChanged(context: Context, connected: Boolean) {
        if (!connected) {
            AutoNotifyManager.cancel(context)
        } else {
            AutoNotifyManager.update(context, AutoAccessibilityService.paused)
        }
    }

    /** 供「无障碍设置」跳转时判断组件是否是我们（调试用）。 */
    fun componentName(context: Context): ComponentName =
        ComponentName(context.packageName, SelectToSpeakService::class.java.name)
}
