# Keep kotlinx.serialization serializers & daemon IPC models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.github.comicfly.agyd.data.protocol.**$$serializer { *; }
-keepclassmembers class io.github.comicfly.agyd.data.protocol.** { *** Companion; }
-keepclasseswithmembers class io.github.comicfly.agyd.data.protocol.** { kotlinx.serialization.KSerializer serializer(...); }
