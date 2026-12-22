# Keep Retrofit/OkHttp/Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class org.opencircle.network.dto.** { *; }
-keep @kotlinx.serialization.Serializable class ** { *; }
