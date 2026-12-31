-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**

# Referenced by android:zygotePreloadName in the merged manifest.
-keep class com.nova.browser.NovaZygotePreload { public <init>(); public void doPreload(android.content.pm.ApplicationInfo); }
# Blood policy JNI exports are resolved by their Java class/method symbol names.
-keep class com.nova.browser.engine.BloodPolicyNative { *; }
