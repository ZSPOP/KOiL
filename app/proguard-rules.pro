# ===== KOiL R8 rules (isMinifyEnabled = true / isShrinkResources = true) =====
#
# Policy: shrink + optimize only, never obfuscate.
#   - CrashReporter writes exception stack traces to Download/KOiL-crash.txt and shows them to users,
#     so readable class and method names are required for diagnosis in the field;
#   - enum name() values such as ThemeMode / Language are persisted in DataStore,
#     and turning obfuscation off removes the "old values cannot be read after a rename" risk at the root.
# Nearly all the size win comes from shrink (removing unreferenced classes, fields and resources); obfuscation adds little.

-dontobfuscate

# Keep line numbers (stack traces need them)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Annotations / generic signatures / inner classes: kotlinx.serialization, Room and the Compose runtime all depend on them
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations

# ===== WorkManager =====
# A WorkRequest stores only the Worker's fully qualified name string and instantiates it by reflection at runtime;
# shrinking it away throws "Could not instantiate ... Worker" straight away.
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-dontwarn androidx.work.**

# ===== kotlinx.serialization =====
# @Serializable classes get a $serializer singleton from the compiler plugin; keep the serializer() factory and companion members so
# Json.decodeFromString can still find the serializer after optimisation.
-keepclassmembers class **$$serializer {
    *;
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontnote kotlinx.serialization.**

# ===== Koin (DI) =====
# singleOf(::X) uses a constructor reference and needs no keep in theory; kept anyway (Koin still has KClass lookup paths internally)
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# ===== Ktor / OkHttp =====
# Ktor selects engines and plugins by name through reflection; optional dependencies (Conscrypt, BouncyCastle, Kotlin-Reflect and so on) are not included, so their missing warnings are ignored.
-keep class io.ktor.client.engine.okhttp.** { *; }
-keep class io.ktor.serialization.kotlinx.json.** { *; }
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn kotlin.reflect.**
-dontwarn kotlinx.coroutines.debug.**

# ===== Room =====
# Room 2.7 ships its own consumer rules; these explicitly cover the generated implementations and entities loaded by class name at runtime.
# AppDatabase_Impl is looked up by Room at runtime as "$databaseClass_Impl";
# each DAO's _Impl is held by generated code, and a missing one after shrink throws ClassNotFoundException or NoSuchMethodError.
# The project already uses -dontobfuscate, so this mainly stops shrink/optimize from removing members nothing references explicitly.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class com.llpop.koil.data.local.AppDatabase_Impl { *; }
-keep class com.llpop.koil.data.local.dao.*_Impl { *; }
-keep class com.llpop.koil.data.local.entity.** { *; }
-dontwarn androidx.room.paging.**

# ===== ML Kit text recognition =====
# ML Kit registers components and instantiates its recognizer runtime through reflection/JNI.
# R8 shrinking/optimization can leave the registrar present while removing or inlining the internal
# component graph, which surfaces as an internal NullPointerException when getClient() is called.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text** { *; }
-keep class com.google.firebase.components.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.internal.mlkit_vision_text**
-dontwarn com.google.firebase.components.**

# ===== Other common false positives =====
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
