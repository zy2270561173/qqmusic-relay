# 保留 Compose / Media3 反射相关类
-keep class com.muyun.yunyin.tv.model.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keepattributes *Annotation*, InnerClasses
-dontwarn org.jetbrains.annotations.**
