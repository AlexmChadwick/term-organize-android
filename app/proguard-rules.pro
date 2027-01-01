# Catalog, backup and widget JSON use generated kotlinx.serialization serializers.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature
-keepclassmembers class app.termorganize.**$$serializer { *; }
-keepclasseswithmembers class app.termorganize.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Glance stores widget class names across updates. WorkManager, Room and
# AppSearch supply consumer rules for workers, databases and the native index.
-keepnames class app.termorganize.widget.* extends androidx.glance.appwidget.GlanceAppWidget
