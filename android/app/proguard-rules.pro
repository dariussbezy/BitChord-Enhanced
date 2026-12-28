# JNA finds its classes and the bindings' structures by name.
-dontwarn java.awt.**
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class com.bitchord.nativecore.** { *; }

-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
