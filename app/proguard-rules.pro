# 高德 SDK 混淆保留
-keep class com.amap.api.** { *; }
-keep class com.autonavi.** { *; }
-keep class com.loc.** { *; }

# Room / Kotlin
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn kotlinx.coroutines.**
