# Keep rules for the minified builds (release and staging). The libraries
# bring their own rules for everything else: kotlinx.serialization (navigation
# routes, sync), Ktor, OkHttp, coroutines, Glance, WorkManager and ML Kit's
# common part. SQLDelight and the shared module use no reflection. 8.4's Notes
# list what was checked.

# ML Kit, under the pairing QR scanner (play-services-code-scanner), finds its
# component registrars by class name in the manifest and creates them by
# reflection with their no-argument constructor. R8 keeps the class names but
# removes the constructors, so ML Kit logs "Could not instantiate …Registrar"
# and the scanner can't start.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

# Glance creates a widget's ActionCallback (TickAction, the list widget's
# checkbox) by reflection with its no-argument constructor. Glance's own rule
# keeps only the class, and R8's full mode then removes the constructor, so
# ticking a task on the widget does nothing.
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
