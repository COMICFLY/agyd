# Keep kotlinx.serialization serializers & daemon IPC models
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.github.comicfly.agyd.data.protocol.**$$serializer { *; }
-keepclassmembers class io.github.comicfly.agyd.data.protocol.** { *** Companion; }
-keepclasseswithmembers class io.github.comicfly.agyd.data.protocol.** { kotlinx.serialization.KSerializer serializer(...); }

# Keep libsu shell reflection entrypoints
-keep class com.topjohnwu.superuser.** { *; }

# Suppress optional runtime dependency warnings from OkHttp / Kotlin / Coil
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
