# JSch 通过反射加载算法类，需保留
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# Compose / Kotlin 元数据
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.**
