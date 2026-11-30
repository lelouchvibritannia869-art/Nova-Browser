-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**

# Referenced by android:zygotePreloadName in the merged manifest.
-keep class com.nova.browser.NovaZygotePreload { public <init>(); public void doPreload(android.content.pm.ApplicationInfo); }
