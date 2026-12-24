# R8 kuralları (Amper release derlemesinde otomatik kullanılır).

# cryptography-kotlin JDK sağlayıcısı BouncyCastle'ı isteğe bağlı kullanır; Android'de yok, gerekmez.
-dontwarn org.bouncycastle.**

# Kriptografi sağlayıcıları ServiceLoader ile bulunur; adları ve kurucuları kalmalı.
-keep class dev.whyoleg.cryptography.** { *; }
-keepnames class dev.whyoleg.cryptography.**
-keep class * implements dev.whyoleg.cryptography.CryptographyProvider { *; }

# kotlinx.serialization: protokol mesajları (sealed Message) yansımasız ama serializer adlarına dayanır.
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class org.percin.ultimatelink.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.percin.ultimatelink.**$$serializer { *; }
-keepclassmembers class org.percin.ultimatelink.** {
    *** Companion;
}

# WebRTC (JNI geri çağrıları adlara bağlıdır).
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Ktor ve eşyordamlar.
-dontwarn io.ktor.**
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn org.slf4j.impl.**
