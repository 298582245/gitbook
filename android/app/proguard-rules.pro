# kotlinx-serialization：保留模型类与生成的 serializer
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class cn.wqwlkj.gitbook.data.**$$serializer { *; }
-keepclassmembers class cn.wqwlkj.gitbook.data.** {
    *** Companion;
}
-keepclasseswithmembers class cn.wqwlkj.gitbook.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# foxlet 离线翻译引擎（JNI + AAR 自带规则之外的保险）
-keep class io.github.yinvoker.foxlet.** { *; }
