package com.tvstandby.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.tvstandby.core.Actions
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.model.Settings
import com.tvstandby.core.model.StandbyMode
import com.tvstandby.core.util.BootFlags
import com.tvstandby.core.util.Logs
import com.tvstandby.core.util.Permissions
import com.tvstandby.core.util.TimeFormat
import com.tvstandby.overlay.FloatingBallService
import com.tvstandby.standby.accessibility.TvLockAccessibilityService
import com.tvstandby.standby.admin.TvDeviceAdminReceiver
import android.provider.Settings as AndroidSettings

/**
 * 设置页（也是首次配置页）。
 *
 * 这是整个 App 唯一的界面：全部用平台控件 + 方向键可聚焦的样式，
 * 保证只有遥控器的电视也能完成“改间隔 / 授权 / 立即待机”等全部操作。
 */
class SettingsActivity : Activity() {

    private lateinit var repository: SettingsRepository

    private lateinit var tvCountdown: TextView
    private lateinit var tvState: TextView
    private lateinit var tvInterval: TextView
    private lateinit var btnMode: Button
    private lateinit var tvLogs: TextView
    private lateinit var tvDiag: TextView

    private lateinit var swClick: Switch
    private lateinit var swWake: Switch
    private lateinit var swBoot: Switch
    private lateinit var swBall: Switch

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            renderCountdown()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        repository = SettingsRepository.get(this)
        bindViews()
        bindListeners()

        repository.setSetupDone(true)
        Logs.i(TAG, "设置页打开")
    }

    override fun onResume() {
        super.onResume()
        render()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 初始化

    private fun bindViews() {
        tvCountdown = findViewById(R.id.tv_countdown)
        tvState = findViewById(R.id.tv_state)
        tvInterval = findViewById(R.id.tv_interval)
        btnMode = findViewById(R.id.btn_mode)
        tvLogs = findViewById(R.id.tv_logs)
        tvDiag = findViewById(R.id.tv_diag)

        swClick = findViewById(R.id.sw_click)
        swWake = findViewById(R.id.sw_wake)
        swBoot = findViewById(R.id.sw_boot)
        swBall = findViewById(R.id.sw_ball)
    }

    private fun bindListeners() {
        btnMode.setOnClickListener { showModePicker() }

        findViewById<Button>(R.id.btn_minus).setOnClickListener { changeInterval(-1) }
        findViewById<Button>(R.id.btn_plus).setOnClickListener { changeInterval(+1) }
        findViewById<Button>(R.id.btn_preset_5).setOnClickListener { setInterval(5) }
        findViewById<Button>(R.id.btn_preset_15).setOnClickListener { setInterval(15) }
        findViewById<Button>(R.id.btn_preset_30).setOnClickListener { setInterval(30) }
        findViewById<Button>(R.id.btn_preset_60).setOnClickListener { setInterval(60) }

        findViewById<Button>(R.id.btn_standby_now).setOnClickListener {
            FloatingBallService.sendAction(this, Actions.STANDBY_NOW)
            toast(R.string.toast_standby_sent)
        }
        findViewById<Button>(R.id.btn_reset_timer).setOnClickListener {
            FloatingBallService.sendAction(this, Actions.RESET_TIMER)
        }
        findViewById<Button>(R.id.btn_start_service).setOnClickListener {
            if (!Permissions.canDrawOverlay(this)) {
                toast(R.string.toast_grant_overlay_first)
                openOverlaySettings()
            } else {
                FloatingBallService.start(this)
                toast(R.string.toast_ball_started)
            }
        }
        findViewById<Button>(R.id.btn_stop_service).setOnClickListener {
            FloatingBallService.sendAction(this, Actions.STOP_SERVICE)
            toast(R.string.toast_service_stopped)
        }
    }

    // ---------------------------------------------------------------- 渲染

    private fun render() {
        val settings = repository.current
        tvInterval.text = getString(R.string.interval_format, settings.intervalMinutes)
        btnMode.text = getString(modeLabel(settings.standbyMode))
        bindSwitches(settings)
        bindPermissions()
        renderCountdown()
        renderDiagnostics()
        tvLogs.text = Logs.dump()
    }

    /**
     * 自检面板：把「配置有没有真的写进磁盘」「开机广播有没有收到」「服务在不在跑」直接摊开。
     * 出问题时用户截一张图就能定位，不必插 adb。
     */
    private fun renderDiagnostics() {
        val builder = StringBuilder()

        builder.append(
            getString(
                if (repository.lastWriteOk) R.string.diag_store_ok else R.string.diag_store_fail,
            )
        )
        builder.append('，')
        builder.append(getString(R.string.diag_store_count, repository.writeCount, repository.appStarts))
        if (repository.writeFailed > 0) {
            builder.append('，')
            builder.append(getString(R.string.diag_store_failed, repository.writeFailed))
        }
        builder.append('\n')

        builder.append(
            getString(if (repository.hasBackup()) R.string.diag_backup_on else R.string.diag_backup_off)
        )
        if (repository.restoredFromBackup) {
            builder.append('，')
            builder.append(getString(R.string.diag_restored))
        }
        builder.append('\n')

        val bootText = BootFlags.lastBootText(this)
        builder.append(
            if (bootText.isEmpty()) getString(R.string.diag_boot_none)
            else getString(R.string.diag_boot, bootText)
        )
        builder.append('\n')

        val startText = BootFlags.lastStartText(this)
        if (startText.isNotEmpty()) {
            builder.append(getString(R.string.diag_start, startText))
            builder.append('\n')
        }

        builder.append(
            getString(if (FloatingBallService.running) R.string.diag_service_on else R.string.diag_service_off)
        )

        tvDiag.text = builder.toString()
    }

    private fun renderCountdown() {
        if (!FloatingBallService.running) {
            tvCountdown.text = getString(R.string.value_placeholder)
            tvState.text = getString(R.string.state_not_running)
            return
        }
        val remaining = (repository.current.nextTriggerAtMillis - System.currentTimeMillis())
            .coerceAtLeast(0L)
        tvCountdown.text = TimeFormat.countdown(remaining)
        tvState.text = getString(
            R.string.state_running,
            getString(modeLabel(repository.current.standbyMode)),
        )
    }

    private fun bindSwitches(settings: Settings) {
        // 先摘掉监听器，避免 setChecked 时回写配置造成循环
        swClick.setOnCheckedChangeListener(null)
        swClick.isChecked = settings.clickToStandby
        swClick.setOnCheckedChangeListener { _, checked -> repository.setClickToStandby(checked) }

        swWake.setOnCheckedChangeListener(null)
        swWake.isChecked = settings.resetOnWake
        swWake.setOnCheckedChangeListener { _, checked -> repository.setResetOnWake(checked) }

        swBoot.setOnCheckedChangeListener(null)
        swBoot.isChecked = settings.autostartOnBoot
        swBoot.setOnCheckedChangeListener { _, checked ->
            repository.setAutostartOnBoot(checked)
            // 同步镜像到设备加密存储：Direct Boot 阶段的开机广播只能读到这一份
            BootFlags.setAutostart(this, checked)
            if (checked) BootCheckJobService.schedule(this)
        }

        swBall.setOnCheckedChangeListener(null)
        swBall.isChecked = settings.ballVisible
        swBall.setOnCheckedChangeListener { _, checked -> repository.setBallVisible(checked) }
    }

    private fun bindPermissions() {
        bindPermissionRow(
            R.id.tv_perm_overlay,
            R.id.btn_perm_overlay,
            Permissions.canDrawOverlay(this),
        ) { openOverlaySettings() }

        bindPermissionRow(
            R.id.tv_perm_admin,
            R.id.btn_perm_admin,
            Permissions.isDeviceAdminActive(this, adminComponent()),
        ) { openDeviceAdmin() }

        bindPermissionRow(
            R.id.tv_perm_accessibility,
            R.id.btn_perm_accessibility,
            Permissions.isAccessibilityEnabled(this, accessibilityComponent()),
        ) { openAccessibilitySettings() }

        bindPermissionRow(
            R.id.tv_perm_battery,
            R.id.btn_perm_battery,
            Permissions.isIgnoringBatteryOptimizations(this),
        ) { openBatterySettings() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bindPermissionRow(
                R.id.tv_perm_notification,
                R.id.btn_perm_notification,
                hasNotificationPermission(),
            ) { requestNotificationPermission() }
        } else {
            val state = findViewById<TextView>(R.id.tv_perm_notification)
            state.text = getString(R.string.perm_not_needed)
            state.setTextColor(color(R.color.text_secondary))
            findViewById<Button>(R.id.btn_perm_notification).isEnabled = false
        }
    }

    private fun bindPermissionRow(stateId: Int, buttonId: Int, granted: Boolean, onClick: () -> Unit) {
        val state = findViewById<TextView>(stateId)
        state.text = getString(if (granted) R.string.perm_granted else R.string.perm_denied)
        state.setTextColor(color(if (granted) R.color.ok else R.color.danger))
        findViewById<Button>(buttonId).setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- 交互

    private fun changeInterval(delta: Int) {
        setInterval(repository.current.intervalMinutes + delta)
    }

    private fun setInterval(minutes: Int) {
        repository.setIntervalMinutes(minutes)
        tvInterval.text = getString(R.string.interval_format, repository.current.intervalMinutes)
        toast(getString(R.string.toast_interval_saved, repository.current.intervalMinutes))
    }

    private fun showModePicker() {
        val modes = StandbyMode.entries
        val labels = modes.map { getString(modeLabel(it)) }.toTypedArray()
        val checked = modes.indexOf(repository.current.standbyMode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.section_mode)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                repository.setStandbyMode(modes[which])
                btnMode.text = getString(modeLabel(modes[which]))
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun modeLabel(mode: StandbyMode): Int = when (mode) {
        StandbyMode.AUTO -> R.string.mode_auto
        StandbyMode.ADMIN -> R.string.mode_admin
        StandbyMode.ACCESSIBILITY -> R.string.mode_accessibility
        StandbyMode.ROOT -> R.string.mode_root
        StandbyMode.KEY_INJECT -> R.string.mode_key_inject
        StandbyMode.SYSTEM_API -> R.string.mode_system_api
    }

    // ---------------------------------------------------------------- 权限跳转

    private fun openOverlaySettings() {
        val withPackage = Intent(
            AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        if (startSafely(withPackage)) return
        if (startSafely(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION))) return
        if (startSafely(
                Intent(
                    AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                )
            )
        ) return
        toast(R.string.toast_no_settings_page)
    }

    private fun openDeviceAdmin() {
        if (Permissions.isDeviceAdminActive(this, adminComponent())) {
            toast(R.string.toast_admin_already)
        }
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent())
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_explanation))
        if (!startSafely(intent)) toast(R.string.toast_no_settings_page)
    }

    private fun openAccessibilitySettings() {
        if (!startSafely(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))) {
            toast(R.string.toast_no_settings_page)
        }
    }

    private fun openBatterySettings() {
        val direct = Intent(
            AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        if (startSafely(direct)) return
        if (startSafely(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return
        if (startSafely(
                Intent(
                    AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                )
            )
        ) return
        toast(R.string.toast_no_settings_page)
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATION) {
            if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                toast(R.string.toast_notification_denied)
            }
            bindPermissions()
        }
    }

    // ---------------------------------------------------------------- 工具

    private fun adminComponent(): ComponentName =
        ComponentName(this, TvDeviceAdminReceiver::class.java)

    private fun accessibilityComponent(): ComponentName =
        ComponentName(this, TvLockAccessibilityService::class.java)

    private fun startSafely(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (t: Throwable) {
        // 很多电视系统裁剪了系统设置页，直接 ActivityNotFound / SecurityException
        Logs.w(TAG, "无法打开系统页面 ${intent.action}: ${t.javaClass.simpleName}")
        false
    }

    private fun toast(resId: Int) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun color(resId: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) getColor(resId) else resources.getColor(resId)

    private companion object {
        const val TAG = "SettingsActivity"
        const val REQ_NOTIFICATION = 1001
    }
}
