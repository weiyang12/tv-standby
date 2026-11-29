package com.tvstandby.core.model

/**
 * 待机（熄屏/锁屏）执行方式。
 *
 * 顺序即“自动模式”的尝试顺序，越靠前越“正规”，越靠后越“强侵入”：
 * ADMIN（设备管理器锁屏）→ ACCESSIBILITY（无障碍锁屏）→ ROOT → KEY_INJECT（注入休眠键）→ SYSTEM_API（PowerManager.goToSleep）
 *
 * 新增方式只需：1) 这里加枚举；2) standby 模块加一个 [com.tvstandby.standby.StandbyStrategy] 实现并注册进控制器。
 */
enum class StandbyMode(val id: String) {
    /** 自动：按策略链依次尝试，任一成功即停止 */
    AUTO("auto"),

    /** 设备管理器 lockNow()：需要用户手动激活设备管理员，兼容性最好，无需 root */
    ADMIN("admin"),

    /** 无障碍服务 performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)：Android 9+ */
    ACCESSIBILITY("accessibility"),

    /** root 执行 `su -c input keyevent 223`（KEYCODE_SLEEP） */
    ROOT("root"),

    /** 通过 Instrumentation 注入 KEYCODE_SLEEP，需要 INJECT_EVENTS（系统签名） */
    KEY_INJECT("key_inject"),

    /** 反射调用 PowerManager.goToSleep()，需要 DEVICE_POWER（系统签名） */
    SYSTEM_API("system_api");

    companion object {
        fun fromId(id: String?): StandbyMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}
