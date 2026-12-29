# Shrinking removes the many unused parts of the Claude library. Names stay readable in crash reports.
-dontobfuscate

# The on-device test runs inside the app and shares these with it.
-keep class com.imheng.screencoach.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }

# A build-time annotation inside the Claude library that is not needed on the phone.
-dontwarn com.google.auto.value.AutoValue
