# ---------------------------------------------------------------------------
# SunDocument 2.7.0 —— R8 规则
#
# 这里的每一条都对应「运行期按字符串找类 / 按反射调方法」的位置，
# 拿掉其中任何一条都可能让某个功能在 release 包里静默失效。
# 没有反射的库（zip4j、junrar、commons-compress、androidsvg）不整体 keep，
# 交给 R8 按引用裁剪，体积才能真的降下来。
# ---------------------------------------------------------------------------

-keepattributes Signature,Exceptions,InnerClasses,EnclosingMethod,MethodParameters
-keepattributes *Annotation*,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations

# 可选依赖：这些库只是「能用到就用」，缺了要静默降级，不能当编译错误
-dontwarn org.json.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn javax.el.**
-dontwarn com.google.common.**
-dontwarn com.google.errorprone.**
-dontwarn org.bouncycastle.**
-dontwarn org.brotli.**
-dontwarn org.conscrypt.**
-dontwarn org.apache.harmony.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.**
-dontwarn com.sun.jna.**
-dontwarn org.objectweb.asm.**
-dontwarn com.sun.nio.**
-dontwarn edu.umd.cs.findbugs.annotations.**
-dontwarn kotlinx.coroutines.debug.**

# ---------------- 本应用 ----------------

# 更新模块：检查更新时用反射读版本信息
-keep class com.suibian.sunfile.update.** { *; }

# MT 插件解释器：插件按类名 / 方法名反射调用这些 API，名字绝不能被改
-keep class com.suibian.sunfile.data.mtapi.** { *; }
-keep class com.suibian.sunfile.data.mtjava.** { *; }

# 无障碍服务、Shizuku Provider 等由系统按清单实例化
-keep class com.suibian.sunfile.MainActivity { <init>(...); }
-keep class com.suibian.sunfile.PickerActivity { <init>(...); }
-keep class com.suibian.sunfile.service.** { *; }

# ---------------- 第三方 ----------------

# Compose × Lifecycle 2.8 的反射桥。
#
# lifecycle-runtime-compose 2.8 的 LocalLifecycleOwner 在类初始化时靠反射拿 Compose UI
# （1.7 以前）提供的那个 CompositionLocal：
#     ClassLoader.loadClass("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt")
#                .getMethod("getLocalLifecycleOwner")
# 拿不到就退回自己新建一个没人 provide 的空 local。首帧只要调用
# collectAsStateWithLifecycle / LifecycleEventEffect，就会抛
#     IllegalStateException: CompositionLocal LocalLifecycleOwner not present
# 表现就是「一打开应用立刻闪退」。
# 这个 getter 只被反射调用，R8 会把它内联掉或改名，所以必须按原类名、原方法名保留。
-keep class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt { *; }

# Shizuku：binder 代理与版本适配类都按类名加载
-keep class rikka.shizuku.** { *; }
-keep class dev.rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# JSch：算法实现类名写在配置里（jsch.kex / jsch.cipher ...），全是反射加载
-keep class com.jcraft.jsch.** { *; }

# SMB 的事件订阅靠 @Handler 注解反射扫描方法
-keepclassmembers class ** {
    @net.engio.mbassy.listener.Handler <methods>;
}
# slf4j 用 ServiceLoader 绑定实现
-keep class org.slf4j.** { *; }

# APK 重签名：ASN.1 解析器按类名构造对象
-keep class com.android.apksig.internal.asn1.** { *; }
-dontwarn com.android.apksig.**

# Smali 反汇编 / 汇编：dexlib2 与 antlr 生成的 parser 都是直接调用，
# 但 R8 不认识它们的入口，整体保留最稳妥
-keep class org.jf.** { *; }
-keep class org.antlr.** { *; }
-dontwarn org.jf.**
-dontwarn org.antlr.**
