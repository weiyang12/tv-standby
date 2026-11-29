# app 模块混淆规则

# 说明：manifest 中声明的组件（Activity/Service/Receiver）由 AAPT 自动生成 keep 规则，无需手写。
# 这里只处理反射相关的边界情况。

# 反射调用 PowerManager#goToSleep / ActivityThread#getInstrumentation 使用的是框架类，不受混淆影响；
# 但为避免 R8 把这些方法名内联优化掉，保留调用点的类名。
-keep class com.tvstandby.standby.strategy.SystemSleepStrategy { *; }
-keep class com.tvstandby.standby.strategy.KeyInjectStrategy { *; }

# 保留日志中的可读类名，便于线上排查（可按需删除）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
