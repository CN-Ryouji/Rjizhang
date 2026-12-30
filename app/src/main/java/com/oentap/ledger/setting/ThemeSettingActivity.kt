package com.oentap.ledger.setting

import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.google.android.material.color.DynamicColors
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.widget.WidgetConfig
import com.oentap.ledger.databinding.SettingThemeActivityBinding

/**
 * 主题与显示（原版 com.cxincx.xxjz.setting.SettingThemeActivity，布局 setting_theme_activity.xml）。
 *
 * 行项目与点击行为照搬原版 initView：动态主题 / 深色模式 / 收支配色 / 金额字体 / 字体大小 /
 * 自定义首页 / 主页导航顺序 / 主页底部导航栏 / 明细列表样式 / 隐藏系统明细 / 记账时间 /
 * 日期简写 / 类别圆形图标 / 账户圆形图标 / 功能开关。
 *
 * 深色模式、收支配色、金额字体和主页导航顺序通过底部单选菜单即时生效。
 */
class ThemeSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingThemeActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingThemeActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_display)
        pushWidgetConfig()
        setupThemeSection()
        setupNavigationSection()
        setupDisplaySection()
        setupIconSection()
    }

    /** 控件层（AmountTextView / BudgetProgressBar）读的是 WidgetConfig，进页面时按设置回填一次。 */
    private fun pushWidgetConfig() {
        WidgetConfig.useSystemFont = settings.fontFollowSystem
        WidgetConfig.expenseRed = settings.amountColorRed
    }

    override fun onResume() {
        super.onResume()
        // 字体大小页返回后同步文案（原版靠 EventBus recreate）
        if (::binding.isInitialized) updateFontScaleText()
    }

    // ---------------- 主题外观 ----------------

    private fun setupThemeSection() {
        // 动态主题：仅 Android 12+ 且系统支持动态取色时可用（原版 f6.d.a() 同一判断）
        val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            DynamicColors.isDynamicColorAvailable()
        if (dynamicSupported) {
            binding.ckbTheme.setCheckedWithoutAnim(settings.dynamicTheme)
            binding.ckbTheme.setOnCheckedChangeListener { _, checked ->
                settings.dynamicTheme = checked
                recreate()
            }
        } else {
            binding.ckbTheme.setCheckedWithoutAnim(false)
            binding.ckbTheme.setSubTitle("当前系统不支持动态主题")
            binding.ckbTheme.isEnabled = false
        }

        binding.tvDark.bindChoice(resources.getStringArray(R.array.setting_theme_dark).toList(), settings.themeMode) { mode ->
            if (mode == settings.themeMode) return@bindChoice
            settings.themeMode = mode
            settings.applyNightMode()
        }

        binding.tvAmountColor.bindChoice(
            resources.getStringArray(R.array.setting_amount_color).toList(),
            if (settings.amountColorRed) 0 else 1
        ) { which ->
            settings.amountColorRed = which == 0
            WidgetConfig.expenseRed = settings.amountColorRed
        }

        binding.tvFont.bindChoice(
            resources.getStringArray(R.array.setting_font).toList(),
            if (settings.fontFollowSystem) 1 else 0,
            labels = listOf(getString(R.string.setting_theme_font), getString(R.string.setting_theme_dark_system))
        ) { which ->
            settings.fontFollowSystem = which == 1
            WidgetConfig.useSystemFont = settings.fontFollowSystem
            recreate()
        }

        updateFontScaleText()
        binding.tvFontScale.setOnClickListener {
            startActivity(Intent(this, FontScaleActivity::class.java))
        }
    }

    private fun updateFontScaleText() {
        binding.tvFontScale.setText(SettingOptions.fontScaleName(settings.fontScale))
    }

    // ---------------- 首页导航 ----------------

    private fun setupNavigationSection() {
        // 原版 tvHome -> HomeDataSettingActivity
        binding.tvHome.setOnClickListener {
            startActivity(Intent(this, HomeSettingActivity::class.java))
        }

        binding.tvBarStyle.bindChoice(
            resources.getStringArray(R.array.setting_bottom_bar).toList(), settings.bottomBarStyle
        ) { which ->
            if (which != settings.bottomBarStyle) settings.bottomBarStyle = which
        }

        // 原版 switchBar 勾选 = 显示底部导航栏（AppConfig hide_home_bottom_tab 取反）
        binding.switchBar.setCheckedWithoutAnim(settings.showBottomBar)
        binding.switchBar.setOnCheckedChangeListener { _, checked ->
            settings.showBottomBar = checked
        }
    }

    // ---------------- 数据展示 ----------------

    private fun setupDisplaySection() {
        // 原版 tvDetailStyle -> DetailStyleSettingActivity
        binding.tvDetailStyle.setOnClickListener {
            startActivity(Intent(this, DetailStyleActivity::class.java))
        }

        binding.switchSystemType.setCheckedWithoutAnim(settings.hideSystemType)
        binding.switchSystemType.setOnCheckedChangeListener { _, checked ->
            settings.hideSystemType = checked
        }

        // 记账时间：勾选 = 显示具体时间
        binding.switchTime.setCheckedWithoutAnim(settings.showTime)
        binding.switchTime.setOnCheckedChangeListener { _, checked ->
            settings.showTime = checked
        }

        binding.switchDateFormat.setCheckedWithoutAnim(settings.shortDateFormat)
        binding.switchDateFormat.setOnCheckedChangeListener { _, checked ->
            settings.shortDateFormat = checked
        }
    }

    // ---------------- 图标 / 功能 ----------------

    private fun setupIconSection() {
        binding.ckbRoundType.setCheckedWithoutAnim(settings.roundCategoryIcon)
        binding.ckbRoundType.setOnCheckedChangeListener { _, checked ->
            settings.roundCategoryIcon = checked
        }

        binding.ckbRoundAccount.setCheckedWithoutAnim(settings.roundAccountIcon)
        binding.ckbRoundAccount.setOnCheckedChangeListener { _, checked ->
            settings.roundAccountIcon = checked
        }

        // 原版 tvFeature -> FeatureSettingActivity
        binding.tvFeature.setOnClickListener {
            startActivity(Intent(this, FeatureSettingActivity::class.java))
        }
    }
}
