package com.tvstandby.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.util.Logs
import com.tvstandby.core.util.Permissions
import com.tvstandby.overlay.FloatingBallService

/**
 * 启动入口 —— **刻意不提供任何界面**。
 *
 * 透明主题 + onCreate 末尾 finish()，视觉上表现为“点一下就没了，只多出一个悬浮球”。
 *
 * 分支：
 * - 首次使用 / 悬浮窗权限被回收 → 跳设置页完成授权（否则悬浮球根本加不上去）；
 * - 已完成配置 → 起前台服务，Toast 提示后退出。
 */
class LaunchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repository = SettingsRepository.get(this)
        val canOverlay = Permissions.canDrawOverlay(this)

        if (!canOverlay || !repository.current.setupDone) {
            Logs.i(TAG, "进入设置页：overlay=$canOverlay setupDone=${repository.current.setupDone}")
            startActivity(Intent(this, SettingsActivity::class.java))
            if (!canOverlay) {
                Toast.makeText(this, R.string.toast_grant_overlay_first, Toast.LENGTH_LONG).show()
            }
        } else {
            Logs.i(TAG, "静默启动前台服务")
            FloatingBallService.start(this)
            Toast.makeText(this, R.string.toast_ball_started, Toast.LENGTH_SHORT).show()
        }

        finish()
    }

    private companion object {
        const val TAG = "LaunchActivity"
    }
}
