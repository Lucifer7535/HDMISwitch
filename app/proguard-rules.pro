# Keep TvInputInfo / MediaRouter reflection targets intact.
-keep class android.media.tv.** { *; }
-keep class android.hardware.hdmi.** { *; }
-keepclassmembers class dev.dedsec.autohdmi.** { *; }
