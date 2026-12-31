# Names stay readable in crash reports.
-dontobfuscate

# The on-device test runs inside the app and shares these with it.
-keep class com.imheng.screencoach.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class androidx.tracing.** { *; }
-keep class androidx.concurrent.futures.** { *; }
