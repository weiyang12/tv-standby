# 服务由 app 模块 manifest 声明，R8 会依据 manifest 自动保留；此处只保护通过字符串约定的入口。
-keep class com.tvstandby.overlay.FloatingBallService { *; }
