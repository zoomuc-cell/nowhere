# NOWHERE R8 rules.
#
# Every screen is a WebView whose HTML calls Kotlin through window.Android.*
# (@JavascriptInterface). The default proguard-android-optimize.txt already
# keeps @JavascriptInterface methods; we also keep the bridge classes' names
# and members so nothing the HTML calls can be removed or renamed.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Our own app code is small; keep it whole so the WebView bridges and the
# JSON field names stay exactly as written. R8 still shrinks the libraries
# (Kotlin, AndroidX, Material, Play services, Billing), which are most of the DEX.
-keep class com.auratechnologies.nowhere.** { *; }

# Keep line numbers for readable crash reports in Play Console
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
