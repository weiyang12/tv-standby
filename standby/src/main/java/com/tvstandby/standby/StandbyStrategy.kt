package com.tvstandby.standby

import android.content.Context
import com.tvstandby.core.model.StandbyMode

/**
 * 一种“让电视进入待机”的具体实现。
 *
 * 新增方式（例如厂商私有广播、HomeKit 联动、串口控制）时：
 * 1. 实现本接口；
 * 2. 在 [StandbyController] 的 strategies 列表里按优先级插入；
 * 3. 在 core 的 [StandbyMode] 增加枚举 + 设置页增加文案。
 */
interface StandbyStrategy {

    val mode: StandbyMode

    /** 是否具备执行条件（权限是否已授予）。**会做 IO 判断，禁止在主线程调用**。 */
    fun isAvailable(context: Context): Boolean

    /**
     * 执行待机。失败必须抛异常，异常信息会展示给用户。
     * **禁止在主线程调用**。
     */
    @Throws(Exception::class)
    fun execute(context: Context)
}

/**
 * 待机执行结果。
 * @param strategyId 实际生效的策略（auto 模式下用于日志与提示）
 */
data class StandbyResult(
    val success: Boolean,
    val strategyId: String,
    val message: String,
) {
    companion object {
        fun success(strategyId: String) = StandbyResult(true, strategyId, "ok")

        fun failure(strategyId: String, message: String) =
            StandbyResult(false, strategyId, message)
    }
}
