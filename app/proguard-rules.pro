# 3.108.31：release 构建保活规则（对照 myMusic 的 release 配方补齐）
# JS 桥：网页兜底脑经 WebView 调 BaoBridge，类与接口方法名不可改名/裁剪
-keep class com.suantangyu.player.BaoBridge { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface *;
}
# QuickJS 包装：JNI 按类名/方法名绑定
-keep class wang.harlon.quickjs.** { *; }
# Cronet 内嵌版：原生层按名加载其 Java 类
-keep class org.chromium.net.** { *; }
