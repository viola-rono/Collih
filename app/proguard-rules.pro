# Telefam Release R8 Full-Mode Hardening & Anti-Reverse-Engineering Rules

-repackageclasses 't.a'
-allowaccessmodification
-overloadaggressively
-optimizationpasses 5
-renamesourcefileattribute Telefam
-keepattributes Signature,*Annotation*,InnerClasses

# Strip all verbose debug & info logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static boolean isLoggable(java.lang.String, int);
}

# Preserve kotlinx.serialization metadata for DTOs and type-safe Navigation routes
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.telefam.company.**$$serializer { *; }
-keepclassmembers class com.telefam.company.** {
    *** Companion;
}

# Preserve Play Integrity and Credential Manager callbacks
-keep class com.google.android.play.core.integrity.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Suppress harmless warnings from optional OkHttp / Play Core references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
