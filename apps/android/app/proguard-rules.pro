# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.rutea.android.core.** { *** Companion; }
-keepclasseswithmembers class app.rutea.android.core.** { kotlinx.serialization.KSerializer serializer(...); }

# ML Kit finds its components by name from the manifest. Without their constructors, reading labels crashes in release only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
