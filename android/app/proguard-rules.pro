# FastShare R8 rules
-keepattributes SourceFile,LineNumberTable
-keep public class * extends java.lang.Exception

# Retrofit: generic signatures, annotations and suspend functions
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface <1>
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-dontwarn retrofit2.KotlinExtensions
-dontwarn retrofit2.KotlinExtensions$*
-keep interface com.fastshare.app.network.FastShareApi { *; }

# Moshi reflection (KotlinJsonAdapterFactory): Kotlin metadata, constructors, fields and names
-keep class kotlin.Metadata { *; }
-keep class kotlin.reflect.jvm.internal.** { *; }
-dontwarn kotlin.reflect.jvm.internal.**
-keep class com.fastshare.app.network.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}
-keepnames @com.squareup.moshi.JsonClass class *

# MediaPipe tasks and protobuf (loaded by JNI and reflection)
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.proto.**
-dontwarn javax.annotation.**
-dontwarn com.google.auto.value.**

# litertlm-android is excluded in build.gradle.kts: it is used only by ImageEmbedder and
# InteractiveSegmenter, never by HandLandmarker, so its references are expected to be absent.
-dontwarn com.google.ai.edge.litertlm.**

# MediaPipe Graph logs through Flogger, whose StackBasedCallerFinder looks up
# com.google.common.flogger.FluentLogger by name; renaming it crashes Hand Mode at start.
-keep class com.google.common.flogger.** { *; }

# Tink's X-Wing HPKE path (XWingHpkeConscryptDecrypt) references android.crypto.hpke.Hpke and
# Message, platform classes newer than compileSdk 36. FastShare never uses X-Wing: KeyWrap
# seals with X25519 + HKDF-SHA256 + AES-256-GCM. Only these two classes, as R8 reported.
-dontwarn android.crypto.hpke.Hpke
-dontwarn android.crypto.hpke.Message
