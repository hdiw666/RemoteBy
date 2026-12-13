# ===== JSch 通过反射加载算法类，需保留 =====
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# ===== Compose / Kotlin 元数据 =====
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-dontnote kotlinx.**
-dontwarn kotlinx.coroutines.**

# ===== JNI：native 方法与其所在的桥接类不能被改名/裁剪，否则 UnsatisfiedLinkError =====
-keepclasseswithmembernames class * {
    native <methods>;
}
# Moonlight / AVNC 的 native 桥接类（JNI OnLoad 按签名查找）
-keep class com.remoteby.app.stream.MoonBridge { *; }
-keep class com.gaurav.avnc.** { *; }
-keep class com.remoteby.app.vnc.** { *; }
-keep class com.remoteby.app.rdp.** { *; }
-dontwarn com.gaurav.avnc.**

# ===== kotlinx.serialization：序列化类的 Companion 与 serializer() 依赖反射 =====
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.KSerializer {
    *** serializer(...);
}
-keep,includedescriptorclasses class com.remoteby.app.data.**$$serializer { *; }
-keepclassmembers class com.remoteby.app.data.** {
    *** INSTANCE;
    *** serializer();
}

# ===== DataStore / 反射构造的数据类 =====
-keep class com.remoteby.app.data.ConnectionProfile { *; }
-keep class com.remoteby.app.data.AppSettings { *; }
-keep class com.remoteby.app.data.GameKeyConfig { *; }
-keep class com.remoteby.app.data.GameKeyBinding { *; }
-keep class com.remoteby.app.data.TunnelConfig { *; }

# ===== BouncyCastle Provider 通过反射实例化 =====
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-dontwarn org.bouncycastle.**

# ===== AndroidX / Compose 运行时 =====
-dontwarn androidx.**
-keep class androidx.compose.runtime.** { *; }
