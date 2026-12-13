-dontwarn org.checkerframework.**
-dontwarn javax.annotation.**

-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
