-keep class dadb.** { *; }
-keep class com.leslie.tvhome.RevivalSyncService { *; }
-keep class com.leslie.tvhome.RevivalSyncService$* { *; }
-keep class com.leslie.tvhome.RevivalAccountService { *; }
-keep class com.leslie.tvhome.RevivalAccountService$* { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# salOS Cloud (OkHttp optional platforms)
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
