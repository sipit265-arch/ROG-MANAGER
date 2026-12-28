# Conservative R8 rules for ROG MANAGER Beta 1.0 (keeps all Android components & dynamic lookups safe).
-keep class com.kynos88.rog.** extends android.app.Activity { *; }
-keep class com.kynos88.rog.** extends android.app.Service { *; }
-keep class com.kynos88.rog.** extends android.service.quicksettings.TileService { *; }
-keep class com.kynos88.rog.** extends android.content.BroadcastReceiver { *; }
-keep class com.kynos88.rog.** extends android.content.ContentProvider { *; }
-keep class com.kynos88.rog.ToastReceiver { *; }
-keep class com.kynos88.rog.LiquidGlassLoadingView { *; }
-keep class com.kynos88.rog.WelcomeGifView { *; }

# Keep Kotlin metadata & attributes useful for diagnostics
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses,EnclosingMethod

# Don't fail release builds on optional compile-time Android SDK references
-dontwarn android.window.**
-dontwarn android.graphics.**
-dontwarn org.json.**

# Keep R resource class references under Termux AAPT2 release builds
-keep class com.kynos88.rog.R { *; }
-keep class com.kynos88.rog.R$* { *; }
