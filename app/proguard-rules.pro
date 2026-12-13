# Kotlinx.serialization generated serializers are accessed reflectively by serializer lookup.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers class com.aleksejeei.amini.data.remote.dto.** {
    <init>(...);
    <fields>;
}
-keepclasseswithmembers class com.aleksejeei.amini.data.remote.dto.** {
    static ** serializer();
}
-keepclassmembers class com.aleksejeei.amini.** {
    @kotlinx.serialization.Serializable <methods>;
}

# Room and coroutines use generated metadata.
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**
-dontwarn org.slf4j.**
