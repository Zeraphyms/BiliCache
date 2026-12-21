# Keep kotlinx.serialization serializers & @Serializable models intact under R8
-keepattributes *Annotation*, InnerClasses, RuntimeVisibleAnnotations, AnnotationDefault
-dontnote kotlinx.serialization.**
-keepclassmembers public class **$$serializer {
    private ** descriptor;
    *** INSTANCE;
}
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** Companion;
}
-keep,allowobfuscation,allowoptimization,allowaccessmodification @kotlinx.serialization.Serializable class * {
    *;
}
-keep class com.bilicache.app.data.model.** { *; }
-keep class com.bilicache.app.data.db.** { *; }
-keep class com.bilicache.app.data.cache.Backup* { *; }

# Keep Media3 ExoPlayer & Room generated classes cleanly
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# jump3r MP3 encoder: only low-level mp3/mpg packages are used (no javax.sound.sampled)
-dontwarn javax.sound.sampled.**
-dontwarn de.sciss.jump3r.lowlevel.**
-dontwarn de.sciss.jump3r.Main**
