# 页间 · 从一篇文章学英语 —— R8 规则（v1.0.10 起 release 开启 isMinifyEnabled）
# 只优化 / 裁剪，不混淆：类名、方法名保持不变，崩溃堆栈可读，任何按名字反射的地方都不受影响。
-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,RuntimeVisibleAnnotations,AnnotationDefault

# kotlinx.serialization：库自带规则之外，再保守地保留本应用所有 @Serializable 类的生成序列化器与伴生对象
-keepclassmembers @kotlinx.serialization.Serializable class app.yejian.english.** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class app.yejian.english.**$$serializer { *; }
-keepclassmembers class app.yejian.english.** {
    *** Companion;
}
-keepclasseswithmembers class app.yejian.english.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room：实体 / DAO / 数据库实现（Room 自带规则 + 保守保留本应用 data 包）
-keep class app.yejian.english.data.** { *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# ViewModel 由 AndroidViewModelFactory 反射构造
-keep class app.yejian.english.AppState { <init>(android.app.Application); }

# pdfbox-android：内部按类路径加载字体 / 资源并有可选依赖
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**

# OkHttp / Okio（库自带规则；可选平台类）
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
