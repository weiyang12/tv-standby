package com.tvstandby.core

/**
 * 跨模块通信契约：Intent action 常量。
 *
 * 之所以放在 core 而不是直接引用具体类：让 overlay 模块（悬浮球/通知）与 app 模块（设置页）
 * 之间保持零编译依赖，只通过字符串契约通信，便于后续把设置页替换成其它实现。
 */
object Actions {

    /** 打开设置页（悬浮球长按、通知按钮、其它 App 均可使用） */
    const val OPEN_SETTINGS = "com.tvstandby.action.OPEN_SETTINGS"

    /** 启动/确保前台服务运行 */
    const val START_SERVICE = "com.tvstandby.action.START_SERVICE"

    /** 立即执行一次待机 */
    const val STANDBY_NOW = "com.tvstandby.action.STANDBY_NOW"

    /** 重置倒计时（从当前时间重新计时） */
    const val RESET_TIMER = "com.tvstandby.action.RESET_TIMER"

    /** 停止前台服务（退出悬浮球） */
    const val STOP_SERVICE = "com.tvstandby.action.STOP_SERVICE"

    /** 看门狗闹钟（服务被系统杀掉后拉起） */
    const val WATCHDOG = "com.tvstandby.action.WATCHDOG"

    /**
     * 启动失败后的重试广播。
     *
     * Android 12+ 在个别 ROM 上会拒绝「后台启动前台服务」，此时
     * [com.tvstandby.overlay.FloatingBallService.start] 会捕获异常并排一个闹钟，
     * 到点后由 overlay 模块的接收器再次尝试。
     */
    const val RETRY_START = "com.tvstandby.action.RETRY_START"
}
