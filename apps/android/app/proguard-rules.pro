# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.rutea.android.core.** { *** Companion; }
-keepclasseswithmembers class app.rutea.android.core.** { kotlinx.serialization.KSerializer serializer(...); }
