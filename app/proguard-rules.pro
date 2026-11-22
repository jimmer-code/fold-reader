# Keep Kotlin serialization and JS interface classes
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
