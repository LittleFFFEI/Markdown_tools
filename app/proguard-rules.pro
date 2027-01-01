# WebView entry points are invoked from JavaScript by name only on the page side.
-keepclassmembers class * extends android.webkit.WebView {
    public *;
}
