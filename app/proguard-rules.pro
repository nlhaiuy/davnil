# 只删没用到的代码，不改名，崩溃日志才看得懂
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# 原生库会从 C 代码里回调这些类
-keep class dev.jdtech.mpv.** { *; }
-keep class me.zhanghai.android.libarchive.** { *; }

# Shizuku 跨进程按名字创建
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# commons-compress 里可选的压缩格式，没有引入对应的库
-dontwarn org.apache.commons.compress.**
-dontwarn org.objectweb.asm.**
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
