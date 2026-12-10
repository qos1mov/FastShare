# FastShare R8 rules
-keepattributes SourceFile,LineNumberTable
-keep public class * extends java.lang.Exception

-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault

# Moshi reflection (KotlinJsonAdapterFactory): Kotlin metadata, constructors, fields and names
-keep class kotlin.Metadata { *; }
-keep class kotlin.reflect.jvm.internal.** { *; }
-dontwarn kotlin.reflect.jvm.internal.**
# The phone-to-phone wire messages are (de)serialised by field name; renaming them breaks the protocol.
-keep class com.fastshare.app.nearby.Wire { *; }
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
# GitHub release JSON is parsed by field name with Moshi reflection.
-keep class com.fastshare.app.update.GithubRelease { *; }
-keep class com.fastshare.app.update.GithubAsset { *; }
