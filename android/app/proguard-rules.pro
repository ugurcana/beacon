# The JavaScript bridge is reached by name from the WebView, which R8 cannot
# see. Minification is off for phase 1, but keep the rule so turning it on
# later cannot silently remove the bridge.
-keepclassmembers class io.github.ugurcana.beacon.BeaconBridge {
    @android.webkit.JavascriptInterface <methods>;
}
