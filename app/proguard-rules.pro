# LWMade Browser release rules.
# The Rust JNI entry points are looked up by the JVM using the exact class
# and method names of RustFilterEngine (Java_com_lwmade_browser_privacy_
# RustFilterEngine_native*). Renaming would break the native library load.
-keepclasseswithmembernames class com.lwmade.browser.privacy.RustFilterEngine {
    native <methods>;
}
-keep class com.lwmade.browser.privacy.RustFilterEngine { *; }
