# 绿果手机版 R8 规则（release 混淆）

# ---- JNI ----
# Rust 侧通过 JNI 按名字查找 native 方法（liblvguo_core.so，ABI v1 稳定），
# native 方法名与签名不可混淆。
-keepclasseswithmembernames class ink.pengfei.lvguo.core.CoreBridge {
    native <methods>;
}
-keepclasseswithmembernames class * {
    native <methods>;
}

# ---- 反射兜底（项目当前无显式反射，防御性保留） ----
-keepclassmembers class * {
    @android.webkit.JavascriptInterface public <methods>;
}

# ---- 保留崩溃行号，便于排查线上问题 ----
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
