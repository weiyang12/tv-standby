package com.tvstandby.overlay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.tvstandby.core.Actions
import com.tvstandby.core.data.SettingsRepository
import com.tvstandby.core.model.Settings
import com.tvstandby.core.util.BootFlags
import com.tvstandby.core.util.Logs
import com.tvstandby.core.util.Permissions
import com.tvstandby.core.util.TimeFormat
import com.tvstandby.standby.ScheduleEngine
import com.tvstandby.standby.StandbyController

/**
 * 常驻前台服务：同时负责「悬浮球」与「倒计时」，是整个 App 唯一的运行载体。
 *
 * 生命周期要点：
 * - onCreate 里立刻 startForeground，避免 Android 8+ 的 5 秒超时崩溃；
 * - START_STICKY：被系统回收后自动重建（重建时 intent 为 null，走默认分支继续计时）；
 * - 屏幕点亮（ACTION_SCREEN_ON）时按配置重置倒计时，符合“电视被重新打开就重新算 15 分钟”的直觉。
 */
class FloatingBallService : Service(), ScheduleEngine.Listener {

    private lateinit var repository: SettingsRepository
    private lateinit var engine: ScheduleEngine
    private lateinit var controller: StandbyController
    private lateinit var powerManager: PowerManager

    private var ball: BallWindow? = null
    private val handler = Handler(Looper.getMainLooper())

    private var retryCount = 0
    private var lastNotifiedSecond = -1L
    private var lastIntervalMinutes = -1
    private var lastBallVisible = true
    private var receiverRegistered = false
    private var dispatching = false

    private val settingsListener: (Settings) -> Unit = { settings -> onSettingsChanged(settings) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val waking = action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT
            if (waking && repository.current.resetOnWake) {
                Logs.i(TAG, "屏幕点亮 → 重新计时")
                retryCount = 0
                engine.reset()
            }
        }
    }

    private val retryRunnable = Runnable { dispatchStandby(isRetry = true) }

    override fun onCreate() {
        super.onCreate()
        running = true
        // 已经起来了：撤销之前排的重试闹钟，并记一笔（设置页自检会显示）
        RetryScheduler.cancel(this)
        BootFlags.recordStart(this, "服务运行中")

        repository = SettingsRepository.get(this)
        controller = StandbyController.get(this)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        lastIntervalMinutes = repository.current.intervalMinutes
        lastBallVisible = repository.current.ballVisible

        // 1) 先占住前台，避免 ANR/崩溃
        NotificationHelper.ensureChannel(this)
        startForeground(
            NotificationHelper.NOTIFICATION_ID,
            NotificationHelper.build(
                this,
                getString(R.string.notif_title_running),
                getString(R.string.notif_text_preparing),
            ),
        )

        // 2) 倒计时引擎（先建引擎，悬浮球初始化时要用到剩余时间）
        engine = ScheduleEngine(repository)
        engine.attach(this)
        engine.onTargetChanged = { at -> Watchdog.arm(this, at) }
        engine.start()

        // 3) 悬浮球（权限缺失时降级为“后台计时 + 通知栏倒计时”）
        createBallIfPossible()

        repository.addListener(settingsListener)
        registerScreenReceiver()
        Logs.i(TAG, "服务启动完成")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            Actions.STANDBY_NOW -> dispatchStandby(isRetry = false)
            Actions.RESET_TIMER -> {
                retryCount = 0
                engine.reset()
                notifyState(getString(R.string.notif_text_reset))
            }
            Actions.STOP_SERVICE -> {
                Logs.i(TAG, "用户主动退出服务")
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // START_STICKY 重建 / 启动服务：确保悬浮球与倒计时都在
                if (!engine.isPaused()) engine.resume()
                if (ball?.isAttached() != true && repository.current.ballVisible) createBallIfPossible()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Logs.i(TAG, "服务销毁")
        running = false
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        repository.removeListener(settingsListener)
        if (::engine.isInitialized) engine.detach()
        ball?.remove()
        ball = null
        Watchdog.cancel(this)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 倒计时回调

    override fun onTick(remainingMs: Long, totalMs: Long) {
        val text = TimeFormat.countdown(remainingMs)
        ball?.render(text, alert = remainingMs <= 60_000L)

        // 通知栏不必每秒刷新：每 30 秒或进入最后一分钟时更新一次
        val seconds = (remainingMs + 999L) / 1000L
        if (seconds != lastNotifiedSecond && (seconds % 30L == 0L || seconds <= 60L)) {
            lastNotifiedSecond = seconds
            NotificationHelper.update(
                this,
                getString(R.string.notif_title_running),
                getString(R.string.notif_text_countdown, text),
            )
        }
    }

    override fun onDue() {
        dispatchStandby(isRetry = false)
    }

    // ---------------------------------------------------------------- 待机调度

    private fun dispatchStandby(isRetry: Boolean) {
        handler.removeCallbacks(retryRunnable)

        // 屏幕本来就是熄的：说明上一次待机已经生效（或用户手动关机），无需再发指令
        val interactive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            powerManager.isInteractive
        } else {
            @Suppress("DEPRECATION")
            powerManager.isScreenOn
        }
        if (!interactive && !isRetry) {
            Logs.i(TAG, "屏幕已熄灭，判定待机已完成，重置倒计时")
            retryCount = 0
            engine.reset()
            return
        }

        if (dispatching) {
            Logs.w(TAG, "上一次待机指令尚未结束，忽略本次触发")
            return
        }
        dispatching = true

        val mode = repository.current.standbyMode
        Logs.i(TAG, "开始执行待机，模式=${mode.id}")
        controller.dispatch(mode) { result ->
            dispatching = false
            if (result.success) {
                retryCount = 0
                Logs.i(TAG, "待机成功，实际策略=${result.strategyId}")
                NotificationHelper.update(
                    this,
                    getString(R.string.notif_title_running),
                    getString(R.string.notif_text_done, result.strategyId),
                )
                engine.reset()
            } else {
                retryCount++
                Logs.e(TAG, "待机失败($retryCount)：${result.message}")
                ball?.render(getString(R.string.ball_failed), alert = true)
                if (retryCount <= MAX_RETRY) {
                    NotificationHelper.update(
                        this,
                        getString(R.string.notif_text_fail_retry_title),
                        result.message.ifBlank { getString(R.string.notif_text_fail_fallback) },
                    )
                    handler.postDelayed(retryRunnable, RETRY_DELAY_MS)
                } else {
                    engine.pause()
                    NotificationHelper.update(
                        this,
                        getString(R.string.notif_text_fail_paused_title),
                        getString(R.string.notif_text_fail_hint),
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- 配置变化

    private fun onSettingsChanged(settings: Settings) {
        if (settings.intervalMinutes != lastIntervalMinutes) {
            lastIntervalMinutes = settings.intervalMinutes
            retryCount = 0
            engine.onIntervalChanged()
        }
        if (settings.ballVisible != lastBallVisible) {
            lastBallVisible = settings.ballVisible
            if (settings.ballVisible) {
                createBallIfPossible()
            } else {
                ball?.remove()
            }
        }
    }

    // ---------------------------------------------------------------- 悬浮球

    private fun createBallIfPossible() {
        if (ball?.isAttached() == true) return
        if (!repository.current.ballVisible) {
            Logs.i(TAG, "悬浮球已按设置关闭")
            return
        }
        if (!Permissions.canDrawOverlay(this)) {
            Logs.w(TAG, "缺少悬浮窗权限，降级为后台计时")
            NotificationHelper.update(
                this,
                getString(R.string.notif_title_running),
                getString(R.string.notif_text_no_overlay),
            )
            return
        }
        if (ball == null) {
            val settings = repository.current
            ball = BallWindow(
                context = this,
                initialX = settings.ballX,
                initialY = settings.ballY,
                onTap = { handleBallTap() },
                onLongTap = { openSettings() },
                onPositionChanged = { x, y -> repository.updateBallPosition(x, y) },
            )
        }
        val created = ball?.show() ?: false
        if (!created) {
            ball = null
            NotificationHelper.update(
                this,
                getString(R.string.notif_title_running),
                getString(R.string.notif_text_no_overlay),
            )
            return
        }
        // 立刻刷一次，避免出现默认的 15:00 占位文本
        ball?.render(TimeFormat.countdown(engine.remainingMs()), alert = false)
    }

    private fun handleBallTap() {
        if (repository.current.clickToStandby) {
            dispatchStandby(isRetry = false)
        } else {
            openSettings()
        }
    }

    private fun openSettings() {
        // 指定包名（非隐式）+ NEW_TASK：持有 SYSTEM_ALERT_WINDOW 的应用属于
        // Android 10+ 后台启动 Activity 限制的豁免场景，这里能正常拉起设置页。
        runCatching {
            val intent = Intent(Actions.OPEN_SETTINGS)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }.onFailure { Logs.e(TAG, "打开设置页失败", it) }
    }

    // ---------------------------------------------------------------- 杂项

    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            receiverRegistered = true
        }.onFailure { Logs.e(TAG, "注册亮屏广播失败", it) }
    }

    private fun notifyState(text: String) {
        NotificationHelper.update(this, getString(R.string.notif_title_running), text)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务里划掉 App 时不停服务（本 App 没有“最近任务”，这里只是保险）
        Logs.i(TAG, "onTaskRemoved，服务继续运行")
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val TAG = "FloatingBallService"
        private const val MAX_RETRY = 2
        private const val RETRY_DELAY_MS = 30_000L

        /** 启动失败最多重试 3 次（10s / 30s / 60s 退避） */
        private const val MAX_START_ATTEMPT = 3

        /** 供看门狗/开机广播判断服务是否存活（进程被杀时自动复位） */
        @Volatile
        var running: Boolean = false
            internal set

        /**
         * 启动前台服务。
         *
         * [attempt] 用于失败重试：0 表示首次；失败后会排一个闹钟，由 [StartRetryReceiver] 递增后重试。
         * 之所以要重试：个别电视 ROM 在开机阶段会拒绝后台启动前台服务，
         * 但过几十秒再试就能成功 —— 直接放弃就会出现「开机没自启，手动点一下才好」的现象。
         */
        fun start(context: Context, attempt: Int = 0) {
            val intent = Intent(context, FloatingBallService::class.java)
                .setAction(Actions.START_SERVICE)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                BootFlags.recordStart(context, if (attempt == 0) "已请求启动" else "重试 #$attempt 已请求")
            } catch (t: Throwable) {
                // Android 12+ 后台启动前台服务可能被系统拒绝（ForegroundServiceStartNotAllowedException）
                Logs.e(TAG, "启动服务失败（第 $attempt 次）", t)
                BootFlags.recordStart(context, "启动失败:${t.javaClass.simpleName}")
                if (attempt < MAX_START_ATTEMPT) {
                    RetryScheduler.schedule(context, attempt)
                }
            }
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, FloatingBallService::class.java).setAction(action)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (t: Throwable) {
                Logs.e(TAG, "发送指令 $action 失败", t)
            }
        }
    }
}
