# JNI：native 方法的名字不能被混淆，否则 System.loadLibrary 后找不到符号
-keepclasseswithmembernames class moe.rui.webtoon.core.RustBridge {
    native <methods>;
}

# kotlinx.serialization 生成的 serializer
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class moe.rui.webtoon.data.** {
    *** Companion;
}
-keepclasseswithmembers class moe.rui.webtoon.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
