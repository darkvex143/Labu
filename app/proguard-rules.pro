-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.darkvex.labu.ai.gf.nativebridge.** { *; }
-keepclassmembers class com.darkvex.labu.ai.gf.nativebridge.** {
    native <methods>;
}
-keep class com.darkvex.labu.ai.gf.live.protocol.** { *; }
-keep class com.darkvex.labu.ai.gf.data.config.** { *; }
-keep class com.darkvex.labu.ai.gf.mcp.protocol.** { *; }
-keep class com.darkvex.labu.ai.gf.telegram.model.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
