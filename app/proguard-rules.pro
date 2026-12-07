# 3.108.52-release：R8 规则（只做 release 构建用）。
# 审计结论（2026-12-07）：无 Gson/Moshi/kotlinx.serialization（JSON 全走
# org.json，无反射序列化）；无 Class.forName/DexClassLoader；唯一 getIdentifier
# 是系统资源 status_bar_height（android 包），不受资源压缩影响。
# 以下 keep 均为点名式；拿不准的宁可保留——release 坏掉比少压一点体积严重。

# BaoBridge：网页经 window.BaoBus.* 按方法名调用（@JavascriptInterface）。
# AGP 默认规则已保留 @JavascriptInterface 方法，这里再显式保留整个类防误删。
-keep class com.suantangyu.player.BaoBridge {
    <methods>;
}

# KeepAliveService：前台服务 + MediaSession。manifest 引用由 AGP 自动保留，
# 成员显式保留（binder 表面与媒体会话回调）。
-keep class com.suantangyu.player.KeepAliveService {
    <methods>;
}

# MediaSessionCompat：KeepAliveService 里的媒体会话入口
#（androidx.media 自带 consumer 规则，这里再点名一次）。
-keep class androidx.media.session.MediaSessionCompat {
    <methods>;
}

# QuickJS（LxEngine 解析引擎）：JNI + 引擎类。包名是 com.whl.quickjs
#（Maven 坐标 wang.harlon.quickjs 只是 group）。引擎被剥掉则全部音源解析失效。
-keep class com.whl.quickjs.** {
    *;
}

# Cronet（org.chromium.net）：JNI + 网络栈引擎类。
-keep class org.chromium.net.** {
    *;
}

# JNI 通用规则：所有 native 方法名不能被混淆。
-keepclasseswithmembernames class * {
    native <methods>;
}
