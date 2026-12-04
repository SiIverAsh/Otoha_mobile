# Preserve source file names and line numbers in local crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.otoha.**$$serializer { *; }
-keepclassmembers class io.github.otoha.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.otoha.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Jsoup platform warnings
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
