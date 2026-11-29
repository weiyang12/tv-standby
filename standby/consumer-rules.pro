# 策略类通过反射/字符串被系统或 R8 间接引用，保守起见保留入口类名。
-keep class com.tvstandby.standby.strategy.** { *; }
-keep class com.tvstandby.standby.admin.** { *; }
-keep class com.tvstandby.standby.accessibility.** { *; }
