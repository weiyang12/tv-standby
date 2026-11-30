# 定时待机（TV Standby Timer）

电视端定时待机工具：**默认每 15 分钟触发一次电视待机**，间隔可由用户配置并持久保存；启动后**不显示任何主界面**，全屏只保留一个悬浮球，球面实时显示距离下次待机的倒计时；支持开机自启，自启后同样只显示悬浮球。

- 语言：Kotlin（无 AndroidX / AppCompat / Material 等任何第三方依赖）
- minSdk 21 / targetSdk 34 / compileSdk 34
- 4 个 Gradle 模块，便于后续扩展
- **实测体积：Release APK 68.0 KB（69,605 字节），Debug APK 862 KB**
- 云端 CI 已出包：[Releases v1.0.1](https://github.com/weiyang12/tv-standby/releases/tag/v1.0.1)

---

## 1. 目录结构（模块化设计）

```
TvStandby/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── app/                          # 壳工程：入口、设置页、开机广播、Manifest（权限都集中在这）
│   ├── src/main/AndroidManifest.xml
│   └── src/main/java/com/tvstandby/app/
│       ├── TvStandbyApplication.kt
│       ├── LaunchActivity.kt          # 透明入口，无界面
│       ├── SettingsActivity.kt        # 唯一界面：遥控器可操作的配置面板
│       ├── BootReceiver.kt            # 开机自启
│       └── WatchdogReceiver.kt        # 看门狗兜底
├── core/                         # 纯逻辑：配置、权限检测、日志、时间格式、跨模块契约
│   └── com/tvstandby/core/{model,data,util,Actions.kt}
├── standby/                      # 倒计时引擎 + 待机策略链
│   └── com/tvstandby/standby/
│       ├── ScheduleEngine.kt          # 倒计时（绝对时间驱动）
│       ├── StandbyController.kt       # 策略调度（AUTO 依次降级）
│       ├── StandbyStrategy.kt         # 扩展点接口
│       ├── strategy/*.kt              # 5 种待机实现
│       ├── admin/TvDeviceAdminReceiver.kt
│       └── accessibility/TvLockAccessibilityService.kt
└── overlay/                      # 悬浮球 + 前台服务 + 通知 + 看门狗闹钟
    └── com/tvstandby/overlay/
        ├── FloatingBallService.kt     # 唯一常驻载体
        ├── BallWindow.kt              # 可拖拽悬浮球
        ├── NotificationHelper.kt
        └── Watchdog.kt
```

依赖方向（单向、无环）：

```
app ──► overlay ──► standby ──► core
 └──────────────────────────────┘
```

- `core` 不认识任何 UI/服务，可单独复用到别的 App。
- `overlay` 与 `app` 之间**没有编译依赖**：跨模块通信只用 `core/Actions.kt` 里的 action 字符串（`OPEN_SETTINGS` 等），所以以后想把设置页换成 Web/语音入口，不用改 overlay。
- 新增待机方式 = `standby/strategy` 加一个类 + 在 `StandbyController` 注册 + `StandbyMode` 加枚举，其余代码零改动。

---

## 2. 权限清单

全部在 `app/src/main/AndroidManifest.xml` 中声明（集中一处便于审计）。

| 权限 | 级别 | 用途 | 不授予的后果 |
|---|---|---|---|
| `SYSTEM_ALERT_WINDOW` | 特殊（用户手动开启） | 显示悬浮球（系统级叠加窗口） | 悬浮球不显示，仍后台计时 + 通知栏倒计时 |
| `FOREGROUND_SERVICE` | 普通 | 常驻倒计时服务 | 无法运行（Android 8+ 必需） |
| `FOREGROUND_SERVICE_SPECIAL_USE` | 普通 | targetSdk 34 要求前台服务声明类型 | Android 14 上启动即崩 |
| `RECEIVE_BOOT_COMPLETED` | 普通 | 开机自启 | 开机不会自动起来 |
| `POST_NOTIFICATIONS` | 运行时（13+） | 前台服务通知可见 | 服务照常跑，通知栏看不到倒计时 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 特殊（用户手动） | 申请电池优化白名单 | 待机后服务可能被冻结，倒计时暂停 |
| `WAKE_LOCK` | 普通 | 看门狗闹钟 `RTC_WAKEUP` | 兜底闹钟可能不准时 |

另外两项是「用户授权但不在 Manifest 里」的能力，通过设置页引导：

| 能力 | 申请方式 | 用途 |
|---|---|---|
| 设备管理器（`force-lock` 策略） | `ACTION_ADD_DEVICE_ADMIN` | `lockNow()` 锁屏待机，兼容性最好 |
| 无障碍服务（`GLOBAL_ACTION_LOCK_SCREEN`） | 系统「无障碍」设置 | 没有设备管理器入口的 TV 上的替代方案 |

> 无障碍服务已刻意配置 `canRetrieveWindowContent=false`：不读屏、不监听任何输入，只调用一次 `performGlobalAction`，避免被 ROM 判定为高风险。

---

## 3. 开机自启配置

**代码侧：四条通道，逐级兜底**（v1.0.1 重写，原版本只有第一条，遇到国产 ROM 基本必挂）

| 通道 | 组件 | 说明 |
|---|---|---|
| 1 | `BootReceiver` + `BOOT_COMPLETED` | 标准开机广播（用户解锁后送达） |
| 2 | `BootReceiver` + `LOCKED_BOOT_COMPLETED` | Direct Boot 阶段就到达；此时只读**设备加密存储**里的自启标记，等解锁后再拉服务 |
| 3 | `StartRetryReceiver` + `AlarmManager` | 服务启动抛异常时按 10s / 30s / 60s 退避重试，不再「试一次就放弃」 |
| 4 | `BootCheckJobService`（`setPersisted(true)`） | 由系统持久化的 JobScheduler 任务，**重启后依然存活**，10 分钟一次心跳，发现服务不在就拉起 |

监听的广播：

```
android.intent.action.BOOT_COMPLETED            <!-- 标准开机 -->
android.intent.action.LOCKED_BOOT_COMPLETED     <!-- Direct Boot（未解锁） -->
android.intent.action.QUICKBOOT_POWERON         <!-- 部分盒子「快速开机」 -->
com.htc.intent.action.QUICKBOOT_POWERON         <!-- 变体 -->
android.intent.action.MY_PACKAGE_REPLACED       <!-- 覆盖安装后恢复悬浮球 -->
```

收到广播后只会调 `FloatingBallService.start()` —— **不拉起任何 Activity，所以自启后同样只有悬浮球**。若用户在设置里关掉「开机自动启动」，`BootReceiver` 直接 return。

有两个曾经的坑，现在都在代码里处理掉了：

- **自启开关读成默认值**：解锁前普通 `SharedPreferences` 是空视图，会把「已开启」读成「未开启」。现在开关镜像在 `createDeviceProtectedStorageContext()` 的 prefs 里（`BootFlags`），Direct Boot 阶段也能读到真实值。
- **解锁前启动服务**：服务要读凭据加密存储，解锁前启动会读到空配置。现在解锁前只排一个 30 秒后的重试，解锁后自动拉起。

**系统侧**（必须在电视上手动做一次，否则会被 ROM 杀掉）：

1. 设置 → 应用 → 定时待机 → **自启动 / 允许后台运行** 打开；
2. 设置 → 电池 / 省电 → **忽略电池优化**（设置页有直达按钮）；
3. 部分品牌还需在「后台任务清理白名单」「锁屏清理」里加入本应用。

常见电视/盒子路径参考：小米电视（应用管理 → 自启动）、当贝/极光（系统设置 → 应用 → 特殊权限）、华为智慧屏（应用启动管理 → 手动管理）、原生 Android TV（设置 → 应用 → 特殊访问权限 → 电池优化）。

> 应用被「强行停止」过一次后，系统会把它的所有广播（含 `BOOT_COMPLETED`）挂起，直到用户手动再打开一次 —— 这是 Android 的既定行为，任何第三方 App 都绕不过去。持久化 Job 任务在这种状态下同样不会执行。

---

## 4. 待机触发逻辑

### 4.1 触发链路

```
ScheduleEngine 到点 → onDue() → dispatchStandby()
   ├─ 屏幕已熄灭？ → 视为待机已完成，直接重置倒计时（不重复发指令）
   └─ 屏幕亮着 → StandbyController.dispatch(mode)
          ├─ 成功 → 通知栏提示 → engine.reset()（重新计时）
          └─ 失败 → 30 秒后重试，最多 2 次 → 仍失败则暂停倒计时 + 红球 + 通知告警
```

### 4.2 五种待机策略（`AUTO` 模式按此顺序依次尝试，任一成功即停）

| 顺序 | 策略 | 实现 | 前提 | 说明 |
|---|---|---|---|---|
| 1 | `ADMIN` | `DevicePolicyManager.lockNow()` | 已激活设备管理器 | 最「正规」，无需 root，TV 上表现为锁屏熄屏 |
| 2 | `ACCESSIBILITY` | `performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)` | 已开启无障碍服务，Android 9+ | 没有设备管理器入口的电视用它 |
| 3 | `ROOT` | `su -c input keyevent 223` | 已 root | `KEYCODE_SLEEP` 最接近物理电源键 |
| 4 | `KEY_INJECT` | `Instrumentation.sendKeyDownUpSync(KEYCODE_SLEEP)` | `INJECT_EVENTS`（系统签名） | 普通安装会抛 `SecurityException`，被捕获后自动降级 |
| 5 | `SYSTEM_API` | 反射 `PowerManager.goToSleep()` | `DEVICE_POWER`（系统签名） | 系统应用/预装场景 |

用户可在设置页把模式锁定为其中任意一种（例如只允许 root 方案），锁定后不做降级。

所有策略都在**单线程池**执行（root、无障碍调用可能阻塞），结果回调切回主线程，因此服务端代码完全不需要考虑线程问题；反射/系统调用全部 `try-catch` 包裹，单条策略失败不影响后续策略。

### 4.3 前台服务生命周期

- `onCreate` 第一件事就是 `startForeground()`（Android 8+ 5 秒超时保护），且 manifest 里声明了 `foregroundServiceType="specialUse"`（Android 14 必需）；
- `START_STICKY`：被系统回收后自动重建，重建时 `intent == null`，走「续算倒计时」分支；
- `onDestroy` 中彻底清理：注销广播、移除悬浮球、取消闹钟、解绑引擎，避免重复悬浮球；
- 通知栏提供「立即待机 / 重新计时 / 设置 / 退出」四个动作——遥控器点不到悬浮球时的备用入口。

### 4.4 看门狗（防「服务被杀后彻底不动」）

每次重置倒计时都会用 `AlarmManager.setAndAllowWhileIdle()` 在「目标时间 + 10s」设一个兜底闹钟（非精确闹钟，**不需要** `SCHEDULE_EXACT_ALARM` 权限）。到点后若 `FloatingBallService.running == false`，`WatchdogReceiver` 立刻重新拉起服务；服务重建时读取持久化的目标时间，发现已过期就立即执行一次待机。

---

## 5. 倒计时刷新逻辑

### 5.1 三条原则

1. **绝对时间驱动**：只存「下一次待机的目标时间戳」，每秒都用 `now` 重新算 `remaining`，不用 `postDelayed(1000)` 累加 —— 不存在累积误差，即使某次 tick 被 GC 拖到 1.3s 后，显示的时间依然正确。
2. **只在秒数变化时刷新**：`second != lastRenderedSecond` 才回调 `onTick`，`render()` 里再比对文本，文本没变就不 `setText`，避免每帧 measure/layout。倒计时文本由 `TimeFormat.countdown()` 统一格式化（<1h 显示 `mm:ss`，≥1h 显示 `h:mm:ss`，毫秒向上取整）。
3. **目标持久化**：每次 `start()/reset()` 都写 `SharedPreferences`，进程被杀/重启后**续算剩余时间**，而不是从头再来 15 分钟。

```kotlin
// ScheduleEngine.ticker 核心
val remaining = targetAt - System.currentTimeMillis()
if (remaining > totalMs + 5s) { reset(); return }        // 系统时间被大幅回拨 → 纠正
val second = (remaining.coerceAtLeast(0) + 999) / 1000
if (second != lastRenderedSecond) { onTick(...) }         // 秒变化才刷 UI
if (remaining <= 0) { if (!dueFired) { dueFired = true; onDue() }; return }
handler.postDelayed(this, (1000 - remaining % 1000).coerceIn(150, 1000))  // 对齐整秒边界
```

### 5.2 边界处理

| 场景 | 行为 |
|---|---|
| 屏幕点亮 / 用户唤醒（`ACTION_SCREEN_ON`、`ACTION_USER_PRESENT`） | 按配置「电视重新点亮后重新计时」（默认开）重置倒计时，符合“人回来了就重新算 15 分钟”的直觉 |
| 灭屏期间到点 | 判定“待机已完成”，只重置计时，不重复发指令 |
| 熄屏后被 Doze 冻结，唤醒时发现已超时 | 剩余时间变负 → 立即执行一次待机 |
| 系统时间被回拨 | 剩余时间 > 一个周期 + 5s → 判定时钟异常，重新计时 |
| 用户在设置页改间隔 | `SettingsRepository` 监听器 → `engine.onIntervalChanged()` → 立即按新间隔重新计时（部分 Android 会重建 Activity，靠 SharedPreferences 兜住） |
| 通知栏刷新 | 节流：每 30 秒或最后一分钟内才更新一次，避免每秒 notify 造成耗电与闪烁 |
| 悬浮球被拖到屏幕外 | 拖动时按 `displayMetrics` 夹取坐标，松手后位置持久化，下次开机回原位 |
| 待机连续失败 | 暂停倒计时（球变红显示「失败」+ 通知告警），避免「失败→重试→失败」无限循环 |

### 5.3 悬浮球本身

- `TYPE_APPLICATION_OVERLAY`（Android 8+）/ `TYPE_PHONE`（低版本兼容），`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`；
- **不抢焦点**：遥控器的方向键/OK 键照常交给电视界面，不会出现“焦点被悬浮球吞掉”；
- 交互：拖动移位、单击立即待机（可关，关闭后单击打设置）、长按 700ms 打开设置页；
- 加悬浮球失败（权限被回收、ROM 禁止叠加）时**不崩溃**，自动降级为「后台计时 + 通知栏倒计时」。

---

## 6. 基本异常处理

| 异常场景 | 处理方式 |
|---|---|
| 悬浮窗权限被回收 / `addView` 抛 `BadTokenException` | `try-catch` → 失败即降级后台计时，通知栏提示去授权 |
| 设备管理器被取消激活 | `isAvailable()` 返回 false，AUTO 模式自动降级到下一策略；策略失败信息写入通知 |
| 无障碍服务未运行 | 抛「无障碍服务未运行」，策略链继续降级 |
| root 不可用 / `su` 卡住 | `su` 调用带 4 秒守护线程强制 `destroy()`，避免线程永久阻塞 |
| 无系统签名（`INJECT_EVENTS`、`DEVICE_POWER` 缺失） | 捕获 `SecurityException`/`InvocationTargetException`，降级并记录具体原因 |
| 开机被 ROM 拦截后台启动前台服务 | 捕获 `ForegroundServiceStartNotAllowedException` 等，按 10s/30s/60s 退避重试（`RetryScheduler`），并靠持久化 Job 任务兜底 |
| 服务被系统杀掉 | `START_STICKY` 重建 + `AlarmManager` 看门狗 + 持久化 Job 心跳三重兜底 |
| 重复点击悬浮球（上一次指令未结束） | `dispatching` 标志位直接忽略，避免连发多条待机指令 |
| 电视系统缺少某个系统设置页 | `startActivity` 全部走 `startSafely()`，失败就 Toast 提示“请手动在系统设置中授权”，不会 `ActivityNotFoundException` 崩溃 |
| 时间/时区被修改 | 引擎每 tick 校验，异常即重置 |
| 前台服务 5 秒超时 | `onCreate` 第一步 `startForeground`，且通知 channel 提前创建 |
| 排查困难（电视没有 adb） | 设置页「存储与自启自检」+「运行日志」；日志同时写入 `filesDir/tvstandby.log`，**重启后仍能看到上一次开机的记录** |

### 6.1 配置持久化（v1.0.1 重写）

原实现用 `apply()` 异步落盘，在「改完设置直接待机/断电」的电视使用习惯下可能丢数据；更糟的是打断在写 XML 的瞬间会让 `shared_prefs` 文件损坏，Android 会**静默丢弃整个文件**，表现为「配置全部回到默认」。现在的四层策略：

| 层 | 做法 | 解决什么 |
|---|---|---|
| 1 | 所有写入改 `commit()`（同步 + fsync） | 进程被杀 / 突然断电时数据已经落盘 |
| 2 | 每次改配置额外写两份 JSON 备份：`filesDir` + 外部私有目录，临时文件 + `fsync` + 原子改名 | 主存储损坏时能自动还原 |
| 3 | 启动时若「主存储一个键都没有」而备份存在 → 自动恢复并回填 | 断电写坏 / 系统清理导致的全量重置 |
| 4 | 检测 `UserManager.isUserUnlocked`，未解锁时**禁止任何写入** | 解锁前读到空配置后把默认值写回去，这是最隐蔽的一类「配置被重置」 |

设置页的「存储与自启自检」会把这些状态直接摊开：

```
配置存储：写入正常，累计写盘 12 次，进程启动 5 次
备份副本：存在
开机广播：BootReceiver @ 08:12:33（累计 4 次）
上次启动服务：服务运行中 @ 08:12:35
前台服务：运行中
```

判断方法：

- **「累计写盘」每次开机都从 0 开始** → 配置库真的被清掉了（ROM 清理 / 断电损坏），看是否有「备份副本：存在」来确认能否自动恢复；
- **「开机广播」显示从未收到** → 广播被系统拦了，去开电视的「自启动」开关；
- **有广播记录但「前台服务：未运行」** → 广播到了但服务起不来，看下一页日志里的启动失败原因。


---

## 7. 构建与体积

### 7.1 构建

**A. 云端出包（推荐，不用装任何环境）**

仓库带 `.github/workflows/build-apk.yml`：推到 `main` 或手动 `workflow_dispatch`，GitHub 会自动装 JDK 17 + Android SDK 34 + Gradle 8.2，产出两个 APK 并挂到 **Releases** 页：

| 产物 | 说明 |
|---|---|
| `TvStandby-1.0.1.apk` | R8 压缩 + 资源裁剪，体积最小（推荐装这个） |
| `TvStandby-1.0.1-debug.apk` | 调试版，功能相同，用于 R8 产物装不上时兜底 |

直接下载 Releases 里的 APK，U 盘拷到电视安装即可（电视需允许「未知来源应用」）。

**B. 本地构建**

```bash
# 工程带 gradle-wrapper.properties，但仓库不放 wrapper 的 jar（二进制），二选一：
#   A. 用 Android Studio 打开工程 Sync（首次自动补齐 wrapper）
#   B. 本机有 Gradle 8.2+：先执行一次 `gradle wrapper --gradle-version 8.2`

./gradlew :app:assembleDebug     # 调试包
./gradlew :app:assembleRelease   # 发布包（已配置用 debug 签名，可直接安装）
```

首次用 Studio 打开需要 `local.properties`（Studio 会自动生成）：

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

产物：`app/build/outputs/apk/release/app-release.apk`。装到电视：

```bash
adb connect <tv-ip>:5555
adb install -r app-release.apk
```

> 签名说明：为便于个人侧载，`release` 复用了 `debug` 签名配置（`signingConfig = debug`）。
> 若要上应用商店，请在 `app/build.gradle.kts` 里换成自己的 `signingConfigs`。

### 7.2 体积为什么小

| 手段 | 说明 |
|---|---|
| 零第三方依赖 | 不引 AndroidX/AppCompat/Material/协程/DI 框架，只用平台 API + Kotlin 标准库 |
| R8 + 资源压缩 | release 开 `isMinifyEnabled` + `isShrinkResources` |
| 语言裁剪 | `resourceConfigurations = ["zh","en"]` |
| 纯矢量图 | 图标、banner、悬浮球背景全部是 `<vector>` / `<shape>`，没有一张 png |
| 无引用的资源 | 没有多语言大图、没有多媒体资源 |
| 模块裁剪 | `nonTransitiveRClass=true`，各模块只生成自己的 R |

实测 Release APK 内部构成（APK 69,605 字节，下列为解压后大小）：

| 条目 | 大小 |
|---|---|
| `classes.dex`（含 R8 裁剪后的 Kotlin stdlib 子集） | 81,768 B |
| `resources.arsc` | 12,388 B |
| `AndroidManifest.xml`（二进制） | 9,668 B |
| `META-INF/CERT.RSA` 等签名文件 | ≈ 3.6 KB |

> v1.0.1 把 `kotlin/**`、`kotlin-tooling-metadata.json` 加进了 `packaging.resources.excludes`，
> 这类文件只有 Kotlin 反射/IDE 工具会读，本工程完全不用，去掉后 APK 从 80.4 KB 降到 68.0 KB。

### 7.3 CI 踩坑记录（都已修好）

| 现象 | 原因 | 处理 |
|---|---|---|
| 工作流 20 秒内失败在 `Setup Android SDK` | `android-actions/setup-android@v3` 内部执行 `sdkmanager tools`，而新版 cmdline-tools 16.x **已移除 `tools` 包**，直接退出码 1 | 弃用该 action，直接用 runner 预装的 `${ANDROID_HOME}`，自己 `sdkmanager --licenses` + 安装 SDK 34 |
| `:core:compileDebugKotlin FAILED`，`Returns are not allowed for functions with expression body` | `Permissions.isAccessibilityEnabled` 写成表达式体却用了 `?: return false`，Kotlin 不允许 | 改为 block body |
| APK 明明生成了却没上传 | 构建步骤串行，前一个变体失败会跳过后续步骤（`continue-on-error` 的步骤在 API 里仍显示 success，容易误判） | 两个变体都加 `continue-on-error`，收集步骤按“文件是否存在”拷贝，全无产物才报错 |

---

## 8. 扩展指引

**新增一种待机方式**（例：厂商私有广播 `com.vendor.SLEEP`）：

```kotlin
// 1) core/model/StandbyMode.kt 加枚举
VENDOR_BROADCAST("vendor_broadcast")

// 2) standby/strategy/VendorBroadcastStrategy.kt
class VendorBroadcastStrategy : StandbyStrategy {
    override val mode = StandbyMode.VENDOR_BROADCAST
    override fun isAvailable(context: Context) = true
    override fun execute(context: Context) {
        context.sendBroadcast(Intent("com.vendor.SLEEP").setPackage("com.vendor.tvservice"))
    }
}

// 3) StandbyController 的 strategies 列表里插入（位置即 AUTO 优先级）
```

**新增一个功能模块**（例：`:widget` 桌面小组件、`:schedule` 多时段计划、`:remote` 手机端控制）：新建 library 模块，依赖 `:core`（需要倒计时/待机就再依赖 `:standby`），在 `app` 里 `implementation(project(":widget"))` 即可，不需要改动已有模块。

**换成非悬浮球 UI**（比如电视角落的小挂件、状态栏图标）：实现新的「展示层」并在 `FloatingBallService` 里替换 `BallWindow`，`ScheduleEngine` 与策略链完全不用动。

---

## 9. 已知限制

1. **遥控器点不到悬浮球**：系统叠加窗口默认不接收 D-Pad 按键（否则会抢电视焦点）。所以配置入口同时提供了「桌面图标（待机设置）」和「通知栏 → 设置」两条路径。
2. **部分 ROM 禁止 `SYSTEM_ALERT_WINDOW`**：此时只能后台计时，倒计时显示在通知栏。
3. **`KEY_INJECT` / `SYSTEM_API` 需要系统签名**：普通安装必然失败并被跳过，属于“有则更好”的兜底策略。
4. **Doze 深度休眠**：若电视进入深度待机（不是我们的待机，而是系统挂起），`Handler` 停止计时，但看门狗闹钟会唤醒并纠正。
5. **首次配置必须手动授权 3 项**（悬浮窗 / 设备管理器或无 root / 电池优化），因为 Android 不允许静默授予。
6. **应用被「强行停止」后无法自启**：这是 Android 的既定行为 —— force-stop 会让应用进入 stopped 状态，所有广播（含 `BOOT_COMPLETED`）与持久化 Job 都不再投递，直到用户手动再打开一次应用。任何第三方 App 都无法绕过，遇到“怎么都不自启”时先确认电视的「应用管理」里没有处于已停用状态。

---

## 10. 变更记录

### v1.0.1

修两个真机反馈的问题，顺带做体积与可观测性优化：

- **自启失效**：自启开关改存 device-protected 存储（Direct Boot 可读）；新增 `LOCKED_BOOT_COMPLETED`；启动失败按 10s/30s/60s 退避重试；新增 `JobScheduler` 持久化守护任务（重启后仍在）。
- **配置被重置**：全部写入改 `commit()` 同步落盘；额外写两份 JSON 备份副本并在主存储损坏/为空时自动恢复；解锁前禁止写盘，避免用默认值覆盖真实配置。
- **可观测性**：日志写入 `filesDir/tvstandby.log`（重启后仍可查）；设置页新增「存储与自启自检」面板。
- **体积**：排除 Kotlin 反射元数据，Release APK 80.4 KB → **68.0 KB**。

### v1.0.0

首个版本：悬浮球倒计时、5 种待机策略链、可配置间隔、开机自启、CI 出包。

