# Keep Kotlinx Serialization models & generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.audiosync.app.protocol.**$$serializer { *; }
-keepclassmembers class com.audiosync.app.protocol.** {
    *** Companion;
}
-keep class com.audiosync.app.protocol.** { *; }
-keep class com.audiosync.app.server.SessionInfoResponse** { *; }

# Keep Android Services & MainActivity entry points
-keep class com.audiosync.app.service.HostSessionService { *; }
-keep class com.audiosync.app.nfc.NdefHceService { *; }

# Ktor / Coroutines / SLF4J optional desktop/JVM references on Android
-dontwarn org.slf4j.**
-dontwarn io.ktor.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn sun.misc.Unsafe
-keep class io.ktor.** { *; }
-keepclassmembers class kotlin.coroutines.jvm.internal.** { *; }

# ZXing & CameraX
-keep class com.google.zxing.** { *; }
-keep class androidx.camera.** { *; }
