package com.tvstandby.core.model

/**
 * 用户可配置的全部状态。
 *
 * 说明：
 * - 该对象是不可变（immutable）的，任何修改都通过 [com.tvstandby.core.data.SettingsRepository] 的 copy 完成；
 * - [nextTriggerAtMillis] 是“下一次待机的绝对时间戳”，持久化后进程被杀也能续算；
 * - [ballX]/[ballY] 使用 [Int.MIN_VALUE] 表示“尚未拖动过，用默认位置”。
 */
data class Settings(
    /** 待机间隔，单位分钟，默认 15 分钟 */
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    /** 待机执行方式，默认自动（按策略链依次尝试） */
    val standbyMode: StandbyMode = StandbyMode.AUTO,
    /** 单击悬浮球是否立即执行待机 */
    val clickToStandby: Boolean = true,
    /** 屏幕点亮（用户唤醒电视）后是否重新计时 */
    val resetOnWake: Boolean = true,
    /** 开机是否自启 */
    val autostartOnBoot: Boolean = true,
    /** 是否显示悬浮球（关闭后仅在后台计时，例如只看倒计时通知） */
    val ballVisible: Boolean = true,
    /** 下一次待机的绝对时间戳（System.currentTimeMillis 基准），0 表示未初始化 */
    val nextTriggerAtMillis: Long = 0L,
    /** 悬浮球 X 坐标（px），默认居中偏右 */
    val ballX: Int = Int.MIN_VALUE,
    /** 悬浮球 Y 坐标（px） */
    val ballY: Int = Int.MIN_VALUE,
    /** 是否完成过首次配置（用于区分“首次启动进设置页”与“后续静默启动”） */
    val setupDone: Boolean = false,
) {
    companion object {
        const val DEFAULT_INTERVAL_MINUTES = 15
        const val MIN_INTERVAL_MINUTES = 1
        const val MAX_INTERVAL_MINUTES = 24 * 60
    }
}
