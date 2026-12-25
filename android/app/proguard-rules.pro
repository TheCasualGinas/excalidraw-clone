-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.excalidraw.android.model.**$$serializer { *; }
-keepclassmembers class com.excalidraw.android.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.excalidraw.android.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.excalidraw.android.io.**$$serializer { *; }
-keepclassmembers class com.excalidraw.android.io.** {
    *** Companion;
}
-keepclasseswithmembers class com.excalidraw.android.io.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.excalidraw.android.spen.** { *; }
