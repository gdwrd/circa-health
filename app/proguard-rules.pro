# Stack traces stay readable, and code that looks a class up by its name still finds it.
-dontobfuscate

# Our own workers, receivers, widget actions and stored data stay whole; an emulator cannot try the ring sync.
-keep class com.nsheremet.circa.** { *; }

# LiteRT-LM ships no rules, and its native library finds these classes and methods by name.
-keep class com.google.ai.edge.litertlm.** { *; }

# WorkManager builds these two by reflection. The rules it and Room bring keep the class but not its constructor, which R8
# then removes: without the first the app crashes at start, without the second no one-time work runs (Sync now, widgets).
-keepclassmembers class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class * extends androidx.work.InputMerger { <init>(); }

# Cloud notes (Koog over Ktor and OkHttp): nobody can run these paths on the emulator, so their libraries stay whole.
-keep class ai.koog.** { *; }
-keep class io.ktor.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# These two service files of libraries above would otherwise be renamed or dropped with the interface they are named after.
-keep class kotlinx.schema.generator.** { *; }
-keep class kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }

# Ktor's debugger check asks a desktop Java class that no Android has; it catches the error and answers "no debugger".
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
