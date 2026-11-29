# Lesbare Absturzprotokolle behalten
-keepattributes SourceFile,LineNumberTable
-keepnames class com.nova.player.** { *; }

-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
