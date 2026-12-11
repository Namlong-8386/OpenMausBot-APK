-keep class com.openmausbot.android.bridge.** { *; }
-keep class com.openmausbot.android.shell.PtyNative { *; }
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
