# JNA finds its classes and the bindings' structures by name.
-dontwarn java.awt.**
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class com.bitchord.nativecore.** { *; }

-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# smbj hands its events out by annotation.
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class com.hierynomus.** { @net.engio.mbassy.listener.Handler *; }
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.kerberos.**
-dontwarn org.bouncycastle.**
-dontwarn java.rmi.UnmarshalException
