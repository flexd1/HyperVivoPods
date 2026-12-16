# Kotlin
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void check*(...);
    public static void throw*(...);
}

-repackageclasses
-allowaccessmodification
-overloadaggressively
-renamesourcefileattribute SourceFile

# Keep Xposed entry point
-keep class dev.hypervivopods.panel.hook.HookEntry { *; }

# Keep all hooker classes (referenced by name in Xposed framework)
-keep class dev.hypervivopods.panel.hook.** { *; }

# Keep Parcelable data classes (used in broadcast extras)
-keep class dev.hypervivopods.panel.utils.miuiStrongToast.data.** { *; }
