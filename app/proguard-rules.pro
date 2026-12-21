# Keep kotlinx.serialization serializers for serializable data packages only
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keep,includedescriptorclasses class org.feyrel.calendar.model.**$$serializer { *; }
-keepclassmembers class org.feyrel.calendar.model.** {
    *** Companion;
}
-keepclasseswithmembers class org.feyrel.calendar.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.feyrel.calendar.crypto.**$$serializer { *; }
-keepclassmembers class org.feyrel.calendar.crypto.** {
    *** Companion;
}
-keepclasseswithmembers class org.feyrel.calendar.crypto.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.feyrel.calendar.sync.**$$serializer { *; }
-keepclassmembers class org.feyrel.calendar.sync.** {
    *** Companion;
}
-keepclasseswithmembers class org.feyrel.calendar.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}
