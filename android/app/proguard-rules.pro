# JNA et UniFFI relient Kotlin et Rust par réflexion, avec les noms des classes, méthodes et champs.
-keepattributes RuntimeVisibleAnnotations,Signature,InnerClasses,EnclosingMethod
-keep class com.sun.jna.** { *; }
-keep class uniffi.tempomoi_ffi.** { *; }
-dontwarn java.awt.**
