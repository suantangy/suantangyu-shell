package com.suantangyu.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import android.view.MotionEvent
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.addCallback
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.roundToInt
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * 酸汤鱼音乐混合壳：WebView 承载现有网页播放器（音频仍由网页 <audio> 播放，
 * 你的几万行代码不用动），原生 ForegroundService 保活 + 通知栏媒体控制。
 *
 * 沉浸式：网页内容延伸到状态栏/导航栏之下（顶部全屏无黑条），
 * 真实系统栏高度注入网页的 --fm-safe-top / --fm-safe-bottom，
 * 页面自己的安全区变量会自动避让，不会被状态栏图标压住。
 */
class MainActivity : AppCompatActivity() {

    companion object {
        /** 你的 Cloudflare Pages 地址，换了部署地址就改这里 */
        const val START_URL = "https://m.858600.xyz/"
        /** 3.96.0：数据模式入口（同源、同一部署里的 shell.html，
         * 页面带 __AQ_DATA_MODE__ 标记、播放页 UI 永不打开） */
        const val DATA_URL = "https://m.858600.xyz/shell.html"
        const val ACTION_CONTROL = "com.suantangyu.player.CONTROL"
        /** 3.69.0：APK 内置页面版本（assets/web/index.html），与页面 aq-ver 标记对应 */
        const val BUNDLED_PAGE_VER = 157
        /** 离线包查更新每进程只跑一次 */
        var pageUpdateChecked = false
        var instance: MainActivity? = null
            private set
    }

    private lateinit var webView: WebView
    private var lastTopCss: Int = 0
    private var lastBottomCss: Int = 0
    /** 当前键盘高度（CSS px），由系统 IME inset 换算；只灌给网页当 --kb-h 用，不动 WebView 布局 */
    private var lastKbCss: Int = 0
    /** 启动闪跳修复：insets 和页面都就绪、注入已画出来后，才显示 WebView */
    private var insetsReady = false
    private var wantInitialLoad = false
    private var pageLoadStarted = false
    private var pageReady = false
    // 3.96.0：数据模式（shell.html 加载成功）。404 回落普通入口
    // 时置 false，工具流/网页版按钮/回落逻辑随之回到旧行为；
    // 仅本进程内有效，下次启动重新试 shell.html
    @Volatile
    var webDataMode = true
    private var revealed = false
    private var earlyInjected = false
    /** 网页桥（本地音乐授权文件夹回调要回调用） */
    private var baoBridge: BaoBridge? = null

    /** 文件选择器回调（音源管理"本地文件"按钮用） */
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // 通知栏按钮 → 转发给网页的 window.__baoCtl（见 web/bridge-snippet.js）
            val action = intent.getStringExtra("action") ?: return
            webView.post {
                webView.evaluateJavascript(
                    "window.__baoCtl && window.__baoCtl('$action')", null
                )
            }
        }
    }

    /** 供 KeepAliveService 直接调用：在网页里执行 JS（通知栏/锁屏按钮直达页面，不经过广播）。
     * 注意：必须走主线程 Handler，不能用 webView.post——App 在后台、WebView 脱离窗口时
     * View.post 的任务会被攒住不执行，导致暂停/切歌指令石沉大海。 */
    private val uiHandler = Handler(Looper.getMainLooper())
    fun runJsOnPage(js: String) {
        if (!::webView.isInitialized) return
        uiHandler.post {
            try {
                webView.evaluateJavascript(js, null)
            } catch (_: Exception) {
            }
        }
    }

    /** 3.75.0：显现门已拆（WebView 全程可见、边下边画，同 WebToApp 壳），
     *  本函数只负责在条件齐时补一次安全区注入。触发点不变：进度 20% 提前
     *  注入点／onPageFinished／insets 就位，三处任一先到都调，revealed 保证
     *  只注一次；其后 insets 变化由监听器里 pageReady 分支补注。注入落地前
     *  页面 --safe-t 另有 env(safe-area-inset-top) 兜底，顶部不会跳。 */
    private fun maybeReveal() {
        if (revealed || !insetsReady || !(pageReady || earlyInjected) || !::webView.isInitialized) return
        revealed = true
        injectSafeArea()
    }

    // —— 3.69.0 离线包：页面主文档从本地供（同源不变，localStorage/设置全保留） ——
    // 优先用已下载的新版（filesDir/webpkg），没有或比内置旧就用 APK 内置页。
    private fun openLocalPage(): InputStream? {
        try {
            val dir = File(filesDir, "webpkg")
            val f = File(dir, "index.html")
            val v = try { File(dir, "ver.txt").readText().trim().toIntOrNull() ?: 0 } catch (_: Exception) { 0 }
            if (f.isFile && f.length() > 500_000L && v >= BUNDLED_PAGE_VER) {
                return FileInputStream(f)
            }
        } catch (_: Exception) {
        }
        return try { assets.open("web/index.html") } catch (_: Exception) { null }
    }

    private fun parsePageVer(text: String): Int? {
        val m = Regex("aq-ver:1_(\\d+)").find(text) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    /** 后台查一次线上页面版本：比本地新才整页下载存好，下次启动生效；全程静默失败、不挡启动 */
    private fun checkPageUpdate() {
        if (pageUpdateChecked) return
        pageUpdateChecked = true
        Thread {
            try {
                val dir = File(filesDir, "webpkg"); dir.mkdirs()
                val savedVer = try { File(dir, "ver.txt").readText().trim().toIntOrNull() ?: 0 } catch (_: Exception) { 0 }
                val localVer = maxOf(BUNDLED_PAGE_VER, savedVer)
                // 只读头部 8KB 找版本标记（不管服务器认不认 Range 都不会整页白下）
                var remoteVer: Int? = null
                val conn = URL(START_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.setRequestProperty("Range", "bytes=0-8191")
                conn.setRequestProperty("User-Agent", "SuantangyuShell")
                conn.inputStream.use { ins ->
                    val buf = ByteArray(8192)
                    var n = 0
                    while (n < buf.size) {
                        val r = ins.read(buf, n, buf.size - n)
                        if (r < 0) break
                        n += r
                    }
                    remoteVer = parsePageVer(String(buf, 0, n, Charsets.UTF_8))
                }
                conn.disconnect()
                val rv = remoteVer ?: return@Thread
                if (rv <= localVer) return@Thread
                val tmp = File(dir, "index.html.tmp")
                val c2 = URL(START_URL).openConnection() as HttpURLConnection
                c2.connectTimeout = 15000; c2.readTimeout = 30000
                c2.setRequestProperty("User-Agent", "SuantangyuShell")
                var ok = false
                if (c2.responseCode == 200) {
                    c2.inputStream.use { ins ->
                        tmp.outputStream().use { out -> ins.copyTo(out) }
                    }
                    ok = tmp.length() > 500_000L && parsePageVer(tmp.readText(Charsets.UTF_8)) == rv
                }
                c2.disconnect()
                if (ok) {
                    val target = File(dir, "index.html")
                    if (target.exists()) target.delete()
                    if (tmp.renameTo(target)) {
                        File(dir, "ver.txt").writeText(rv.toString())
                    } else tmp.delete()
                } else tmp.delete()
            } catch (_: Exception) {
            }
        }.start()
    }

    /** 把系统栏高度注入网页，页面 CSS 的 var(--fm-safe-top/bottom) 自动生效 */
    /** 3.77.0：安全区文档起始注入——赶在页面任何绘制之前把 --fm-safe-top/bottom
     *  和 fm-chrome-full 写进文档。旧路（加载 20% 时 evaluateJavascript 注入）与
     *  第一帧赛跑：页面走缓存来得快时先按 --safe-t=0 画出错位一帧、注入落地再
     *  整页滑回（cheng 2026-11-26 录屏实锤：高约 40dp、停约 0.45 秒后滑回）。
     *  本函数只在首次加载前登记一次（脚本对后续每次导航同样生效），值取登记
     *  时刻的真实 insets；其后 insets 变化仍由 injectSafeArea 实时修正。 */
    private fun safeAreaScript(): String =
        "document.documentElement.classList.add('fm-chrome-full');" +
            "document.documentElement.style.setProperty('--fm-safe-top','" + lastTopCss + "px');" +
            "document.documentElement.style.setProperty('--fm-safe-bottom','" + lastBottomCss + "px')"

    /** 首次加载：等 insets 到手才登记文档起始脚本并 loadUrl——insets 在窗口
     *  首次布局时就到（远早于页面下载），等待不拖慢启动；800ms 兜底防异常
     *  环境下 insets 不来时页面永远打不开（force 用当时的值先加载，后续注入
     *  再修正）。 */
    private fun maybeLoadPage(force: Boolean = false) {
        if (!wantInitialLoad || pageLoadStarted || !(insetsReady || force)) return
        if (!::webView.isInitialized) return
        pageLoadStarted = true
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(webView, safeAreaScript(), setOf("*"))
            }
        } catch (_: Exception) {
        }
        webView.loadUrl(DATA_URL)
    }

    private fun injectSafeArea() {        if (!::webView.isInitialized) return
        webView.post {
            webView.evaluateJavascript(
                // fm-chrome-full：启用页面自己的沉浸式安全区（--safe-t = --safe-t-raw）
                "document.documentElement.classList.add('fm-chrome-full');" +
                    "document.documentElement.style.setProperty('--fm-safe-top','" + lastTopCss + "px');" +
                    "document.documentElement.style.setProperty('--fm-safe-bottom','" + lastBottomCss + "px')",
                null
            )
        }
        // 顺带同步一次键盘高度（页面后到、insets 先到的情况）
        injectKb()
    }

    /**
     * 键盘高度精确版：只把系统 IME 高度灌成 CSS 变量 --kb-h，并给 <html> 挂 kb-on 类；
     * 网页弹窗用 padding-bottom: var(--kb-h) 居中到键盘上方可见区。不改 WebView 高度。
     * 动画全权交给网页的一条 CSS 过渡：值只在这里随 inset 变化更新一次，过渡一笔画完。
     */
    private fun injectKb() {
        if (!pageReady) return
        applyKbCss(lastKbCss)
    }

    private fun applyKbCss(kbCss: Int) {
        runJsOnPage(
            "(function(){try{var h=document.documentElement;" +
                "h.style.setProperty('--kb-h','" + kbCss + "px');" +
                "if(" + kbCss + ">0)h.classList.add('kb-on');else h.classList.remove('kb-on');" +
                "}catch(e){}})()"
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        // —— 沉浸式：内容延伸到系统栏之下，系统栏透明（顶部全屏，不再有黑条） ——
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        // 首页/搜索页是浅色底，状态栏和导航栏图标用深色
        insetsController.isAppearanceLightStatusBars = true
        insetsController.isAppearanceLightNavigationBars = true

        // 3.99.0：主页数据本地化引擎开机装载（数据页在场才推送）
        // 3.102.0：存储接管先行初始化（页面开机要同步拉取），并用已存
        // 的平台给 NativeHomeStore 播种，省得等主页推送校正
        try {
            NativeStorage.init(this)
            val savedPlat = NativeStorage.get("aq_plat")
            if (!savedPlat.isNullOrEmpty()) NativeHomeStore.plat = savedPlat
        } catch (_: Exception) {}
        // 3.105.0：音源配置与 Dock 外观改壳自给（不再等数据页推送）
        try { NativeSources.refresh() } catch (_: Exception) {}
        try { NativeDockSync.apply() } catch (_: Exception) {}
        // 3.106.0：资料库归原生引擎，开机先推一份
        try { NativeLibEngine.push() } catch (_: Exception) {}
        // 3.107.0：设置归原生引擎，开机先推一份
        try { NativeSetEngine.push() } catch (_: Exception) {}
        try { NativeHomeEngine.boot(this) } catch (_: Exception) {}

        webView = WebView(this)
        // 3.75.0：向 WebToApp 壳看齐——不设显现门，WebView 从头可见、边下边画。
        // 3.78.0：删掉 3.75 的 #F3F3F6 底色预刷——它让空屏阶段多出一段实灰，
        // 与系统启动窗的白一帧硬换成一闪（cheng 2026-11-26 定：砍掉第二段）。
        // 3.79.0：但完全不预刷会露黑——WebView 未绘制的硬件表面是纯黑（cheng
        // 录屏实锤：黑段约 1.7 秒、长度随页面到达时间变）。故预刷改白色：与
        // 系统白连成一段，灰段、黑段都没有，页面带着内容一次到位。
        webView.setBackgroundColor(Color.WHITE)
        setContentView(webView)
        setupNativeQueueView()

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            loadsImagesAutomatically = true
        }
        // 渲染进程优先级拉到 IMPORTANT 且不可见时不降级：熄屏/切后台后系统别冻结
        // 网页渲染进程——切歌决策、下一首解析、给服务重新预置续播都靠它的 JS 活着；
        // 被冻住时页面收不到 ended、发不出新地址，原生播放器只能干等（phase-2.6）。
        try {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        } catch (_: Exception) {
        }
        // 网页 → 原生：上报曲名/播放状态，驱动通知栏
        val bridge = BaoBridge(this)
        baoBridge = bridge
        webView.addJavascriptInterface(bridge, "BaoBus")
        webView.webViewClient = object : WebViewClient() {
            // 3.69.0 离线包：主文档走本地副本（同源不变），其余请求一律不碰
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // 3.77.0 定版：离线包已拆——主文档走真网络（3.76 测试版验证：
                // 本地直供让页面各构建阶段挤成一帧闪，走网络后阶段拉开如
                // WebToApp 壳）。拦截函数保留空壳，防后续误接回本地供页。
                return null
            }

            // 3.96.0：shell.html 还没部署（404）→ 回落普通入口、
            // 本进程切回旧行为，装壳与部署的先后不再有关系
            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (webDataMode && request.isForMainFrame &&
                    errorResponse.statusCode == 404 &&
                    request.url.toString().contains("shell.html")
                ) {
                    webDataMode = false
                    view.loadUrl(START_URL)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                // 页面加载完补一次注入（防止 insets 先到、页面后到的情况）
                pageReady = true
                injectSafeArea()
                maybeReveal()
            }
        }
        // 进度起来后 DOM 基本可用，提前注入一次，缩短隐身等待（最终显示仍以校验为准）
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (!earlyInjected && newProgress >= 20 && insetsReady && ::webView.isInitialized) {
                    earlyInjected = true
                    injectSafeArea()
                    // 3.68.0：注入点一到就启动露脸校验，不再等 onPageFinished
                    maybeReveal()
                }
            }
            // 网页 <input type="file">（如音源管理"本地文件"）调起系统文件选择器
            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(fileChooserParams.createIntent())
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }

        // 监听系统栏高度变化（旋转、分屏等），实时注入网页。
        // 键盘：WebView 永远全高，键盘作为系统窗口直接盖在 App 上层（导航栏被盖住是主流行为）；
        // 壳只把系统 IME 高度换算成 CSS px 灌给网页（--kb-h），弹窗居中由网页 CSS 用这个值完成。
        // 刻意不用逐帧动画回调：它在部分输入法上时有时无、采样不匀，逐帧直写拼出来的轨迹
        // 反而不如一条完整的 CSS 过渡顺滑——弹窗动画全权交给网页的一条过渡（见 --kb-h 注释）。
        ViewCompat.setOnApplyWindowInsetsListener(webView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val density = resources.displayMetrics.density
            // 3.86.2 ①：壳里整页比网页版高约 8 CSS px（cheng 双图实测），
            // 注入的顶部安全区 +8 对齐——标题与各页起点、主页 rect 一起下移
            lastTopCss = (bars.top / density).toInt() + 8
            lastBottomCss = (bars.bottom / density).toInt()
            // 3.86.2 ⑦：原生主页底部留白要用与网页同一个安全区值
            NativeHomeStore.safeBottomDp = lastBottomCss
            // 3.97.0：数据页几何自合成的原料（与注入网页的值同源）
            NativeHomeStore.safeTopCss = lastTopCss
            NativeHomeStore.dprF = density
            NativeHomeStore.screenWPx = resources.displayMetrics.widthPixels
            NativeHomeStore.screenHPx = resources.displayMetrics.heightPixels
            insetsReady = true
            maybeLoadPage()
            // 页面已就绪：值变了（旋转/分屏）就补注入
            if (pageReady) injectSafeArea()
            maybeReveal()
            val kbCss = (ime.bottom / density).toInt()
            // 3.85.0：键盘打开时原生 Dock 藏起（网页 Dock 那时也被键盘盖住）
            NativeDockStore.imeOpen = kbCss > 0
            if (kbCss != lastKbCss) {
                lastKbCss = kbCss
                injectKb()
            }
            insets
        }

        // 通知栏控制 → 网页
        val filter = IntentFilter(ACTION_CONTROL)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(controlReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(controlReceiver, filter)
        }

        // Android 13+ 通知权限
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001
            )
        }

        // 返回键：原生队列开着先收它；播放页、详情页同理（3.87.2 补详情页
        // 这一支——3.87.0 漏了它，返回落到 WebView 历史上不可靠、实测直接
        // 退出 App）；再网页能后退就后退，否则退出
        onBackPressedDispatcher.addCallback(this) {
            if (NativeQueueStore.visible) {
                NativeQueueStore.hideSignal++
            } else if (NativePlayerStore.visible) {
                NativePlayerStore.hideSignal++
            } else if (NativeSongSheetStore.visible) {
                // 操作卡开着先关卡（3.88.7 搜索卡立的规矩，3.89.0 起
                // 共用卡同此）——不落 WebView 历史、不穿透退出
                NativeSongSheetStore.close()
            } else if (NativeDetailStore.open) {
                detailAction("close", "")
            } else if (NativeDockStore.page == "search" && NativeSearchStore.received) {
                // 3.88.7：搜索页返回先回主页页签，不直接退出
                NativeDockStore.collapsed = false
                goPageNative("home")
            } else if (NativeDockStore.page == "set" && NativeSetStore.popReady &&
                NativeSetStore.overlay.isNotEmpty()
            ) {
                // 3.93.0：原生弹窗在场时返回先关弹窗——走网页的
                // 关闭处理（其自带的历史回退由它自己完成），壳
                // 不再落 WebView 历史
                val closeAct = when (NativeSetStore.overlay) {
                    "aiConfig" -> "aiClose"
                    "aiModel" -> "aiModelClose"
                    "srcEditor" -> "srcCancel"
                    "update" -> "updCancel"
                    "lxLog" -> "lxClose"
                    "bgLog" -> "bgClose"
                    else -> ""
                }
                if (closeAct.isNotEmpty()) setAction(closeAct, "", "")
            } else if (NativeDockStore.page == "set" && NativeSetStore.received &&
                NativeSetStore.overlay.isEmpty()
            ) {
                // 3.92.0：设置页返回先回主页页签（同搜索页）；网页
                // 弹窗在场时不拦，落到 WebView 历史（日志卡靠它关）
                NativeDockStore.collapsed = false
                goPageNative("home")
            } else if (webView.canGoBack()) webView.goBack() else finish()
        }

        if (savedInstanceState == null) {
            // 3.77.0：不等这里直接加载——等 insets 到手、文档起始脚本登记后再
            // 加载（见 maybeLoadPage）；800ms 兜底防 insets 迟到卡住首屏。
            wantInitialLoad = true
            maybeLoadPage()
            uiHandler.postDelayed({ maybeLoadPage(force = true) }, 800)
        }

        // 启动前台保活服务（通知栏常驻就靠它）
        ContextCompat.startForegroundService(
            this, Intent(this, KeepAliveService::class.java)
        )

        // 3.77.0：离线包已正式拆除（3.76 测试验证：本地直供把空架子压成一帧闪，
        // 走真网络后各阶段拉开、读作正常加载）——不再后台下载页面副本。
    }

    /** 本地音乐多选文件导入（3.61.0）：系统文件选择器回调——逐个文件
     * 取持久读授权，把 URI 名单交桥存档并扫描 */
    private val localFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            return@registerForActivityResult
        }
        val data = result.data ?: return@registerForActivityResult
        val uris = mutableListOf<Uri>()
        data.data?.let { uris.add(it) }
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                try {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                } catch (_: Exception) {
                }
            }
        }
        if (uris.isEmpty()) return@registerForActivityResult
        for (u in uris) {
            try {
                contentResolver.takePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
        }
        try {
            baoBridge?.onLocalFilesPicked(uris)
        } catch (_: Exception) {
        }
    }

    /** 拉起系统文件选择器（多选）：用户一首首选，只有选中的进列表 */
    fun pickLocalFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        localFilesLauncher.launch(intent)
    }

    /** 脚本导入（3.64.0）：系统文件选择器（单选）回调——把选定的
     * 文件 URI 交桥读文本回推页面，不需要持久授权 */
    private val scriptFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            return@registerForActivityResult
        }
        val uri = result.data?.data ?: return@registerForActivityResult
        try {
            baoBridge?.onScriptFilePicked(uri)
        } catch (_: Exception) {
        }
    }

    /** 拉起系统文件选择器选脚本文件（单选） */
    fun pickScriptFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        scriptFileLauncher.launch(intent)
    }

    // 3.90.0：换源菜单的触摸对齐上游——上游菜单没有遮罩层，卡外任何
    // 手势（点按钮、点页签、开始滑动）都直接落到页面上生效，菜单只是
    // 顺手关掉。此前壳里菜单根上铺了全屏 clickable 吞掉卡外触摸：
    // 点外面只关菜单、那一下到不了下面的按钮，滑动也被吞。
    // 改法：菜单不再拦截（见 HomePlatMenu 拆遮罩），Activity 在事件
    // 分发入口看一眼——菜单开着且按下点不在卡片、不在胶囊上，就把
    // 菜单关掉（同步通知网页），事件本身原样放行、绝不消费。
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            NativeHomeStore.platMenuShown
        ) {
            val st = NativeHomeStore
            val x = ev.rawX
            val y = ev.rawY
            val inCard = st.menuCardW > 0 &&
                x >= st.menuCardL && x < st.menuCardL + st.menuCardW &&
                y >= st.menuCardT && y < st.menuCardT + st.menuCardH
            val aL = if (st.menuAnchorW > 0) st.menuAnchorL else st.platRectL
            val aT = if (st.menuAnchorW > 0) st.menuAnchorT else st.platRectT
            val aW = if (st.menuAnchorW > 0) st.menuAnchorW else st.platRectW
            val aH = if (st.menuAnchorW > 0) st.menuAnchorH else st.platRectH
            val inCapsule = aW > 0 &&
                x >= aL && x < aL + aW && y >= aT && y < aT + aH
            if (!inCard && !inCapsule) {
                st.platMenuShown = false
                runJsOnPage("window.__aqPlatMenuClosed&&window.__aqPlatMenuClosed()")
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(controlReceiver)
        } catch (_: Exception) {
        }
        instance = null
        super.onDestroy()
    }

    // 3.90.17：回前台重对 Dock 状态。Dock 显隐是单发事件驱动（网页
    // 加载时推一次、之后靠 DOM 变更再推），壳这边原先回前台从不
    // 对账——某个闸（enabled/detail/hasTrack）在后台期间锁死就
    // 一直缺席（cheng 视频实锤：从灵动岛回 App、主页正常、Dock
    // 整组不出现，滚动刷新都不回来）。回前台时向网页重取一次推
    // 送、并从服务刷新一遍曲目快照，闸按现状重新对齐。首次启动
    // pageReady 未到时跳过（加载自带 kick，不重复）
    override fun onResume() {
        super.onResume()
        if (!pageReady || !::webView.isInitialized) return
        runJsOnPage("window.__aqDockPush&&window.__aqDockPush()")
        runJsOnPage("window.__aqSetPush&&window.__aqSetPush()")
        if (NativeDockStore.enabled) refreshNativeDock()
        syncNativeComposeVisibility()
    }

    // ===== 3.80.0 原生队列（一期试点）=====
    private var queueComposeView: ComposeView? = null
    // 3.86.5：主页独立 ComposeView（糊图走 View.draw 截它）
    private var homeComposeView: ComposeView? = null

    private fun setupNativeQueueView() {
        // 3.86.5：主页先建自己的视图（垫在主盖层之下、网页之上），
        // 位置/尺寸由 syncHomeView 跟快照 rect 对齐
        val homeCv = ComposeView(this)
        homeCv.visibility = View.INVISIBLE
        homeCv.setContent {
            NativeHomeRoot(
                onAction = { act, arg -> homeAction(act, arg) }
            )
        }
        addContentView(homeCv, ViewGroup.LayoutParams(1, 1))
        homeComposeView = homeCv
        // 3.88.0：搜索页独立视图（主页之上、标题层之下、详情视图之下，
        // 全屏）——标题行（headerCv）压在它之上与主页共用同一组件，
        // 详情页（专辑/歌单点开）再盖在最上面。3.88.2 教训：addContentView
        // 后加的压在上层，3.88.0 把本块写在 headerCv 之后，搜索视图的
        // 不透明底把标题行整行埋在下面（cheng 截图：搜索页无标题无胶囊）
        val searchCv = ComposeView(this)
        searchCv.visibility = View.INVISIBLE
        searchCv.setContent {
            NativeSearchRoot(
                onAction = { act, a, b -> searchAction(act, a, b) }
            )
        }
        addContentView(
            searchCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        searchComposeView = searchCv
        // 3.91.0：资料库独立视图（搜索视图之上、标题层之下，全屏）——
        // 层序照搜索页成例：后加的压在上层，标题行必须在它之后建，
        // 否则不透明底会把标题行埋掉（3.88.2 教训）
        val libCv = ComposeView(this)
        libCv.visibility = View.INVISIBLE
        libCv.setContent {
            NativeLibRoot(
                onAction = { act, a, b -> libAction(act, a, b) }
            )
        }
        addContentView(
            libCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        libComposeView = libCv
        // 3.92.0：设置页独立视图（资料库视图之上、标题层之下）——
        // 逐面原生化最后一面，层序同资料库成例
        val setCv = ComposeView(this)
        setCv.visibility = View.INVISIBLE
        setCv.setContent {
            NativeSetRoot(
                onAction = { act, a, b -> setAction(act, a, b) }
            )
        }
        addContentView(
            setCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setComposeView = setCv
        // 3.87.13：标题行单独一层（同上游 DOM：.header 是主页上方的独立
        // 横条、不在主页里）——夹在主页视图与详情视图之间，固定画着，
        // 详情整层从它上面盖过/滑开，不再有任何显隐开关。3.87.12 曾把它
        // 塞进主页视图，但主页视图的框从横条下方才开始，标题被画到框
        // 外裁掉（cheng 截图实锤），故改独立层。3.88.2：搜索视图插在它
        // 与主页视图之间（先于它 addContentView，标题行压在搜索之上）
        val headerCv = ComposeView(this)
        headerCv.setContent { HomeHeaderNative() }
        addContentView(
            headerCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        // 3.87.0：详情页独立视图（主页之上、主盖层之下，全屏）
        val detailCv = ComposeView(this)
        detailCv.visibility = View.INVISIBLE
        detailCv.setContent {
            NativeDetailRoot(
                onAction = { act, arg -> detailAction(act, arg) }
            )
        }
        addContentView(
            detailCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        detailComposeView = detailCv
        NativeDetailStore.onHidden = {
            detailComposeView?.visibility = View.INVISIBLE
            // 3.90.12：详情页真正关完，此刻才释放 Dock 的 detail
            // 状态，导航栏的回位动画从这里开始跑（对齐网页时序）
            NativeDockStore.detail = NativeDockStore.detailWeb
        }
        val cv = ComposeView(this)
        cv.visibility = View.GONE
        cv.setContent {
            // 3.89.0：共用操作卡的真糊第二层——卡打开期间把卡以下内容
            // （菜单/Dock/播放页/队列）录成糊图层供卡片切（Dock 玻璃同
            // 配方：半尺寸、BlurEffect 75 Clamp、饱和 1.85）；平时不录
            val underLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
            var underFxSet by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            androidx.compose.runtime.SideEffect {
                NativeSongSheetStore.underLayer = underLayer
                if (!underFxSet && Build.VERSION.SDK_INT >= 31) {
                    underFxSet = true
                    try {
                        underLayer.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                            75f, 75f, androidx.compose.ui.graphics.TileMode.Clamp
                        )
                        val sat = 1.85f
                        underLayer.colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                            androidx.compose.ui.graphics.ColorMatrix(
                                floatArrayOf(
                                    0.213f + 0.787f * sat, 0.715f - 0.715f * sat, 0.072f - 0.072f * sat, 0f, 0f,
                                    0.213f - 0.213f * sat, 0.715f + 0.285f * sat, 0.072f - 0.072f * sat, 0f, 0f,
                                    0.213f - 0.213f * sat, 0.715f - 0.715f * sat, 0.072f + 0.928f * sat, 0f, 0f,
                                    0f, 0f, 0f, 1f, 0f
                                )
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            }
            androidx.compose.foundation.layout.Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned {
                        val pos = it.positionInWindow()
                        NativeSongSheetStore.underLeftPx = pos.x.roundToInt()
                        NativeSongSheetStore.underTopPx = pos.y.roundToInt()
                    }
                    .drawWithContent {
                        if (NativeSongSheetStore.visible && Build.VERSION.SDK_INT >= 31) {
                            val cds = this
                            try {
                                underLayer.record(
                                    androidx.compose.ui.unit.IntSize(
                                        (size.width / 2f).toInt(),
                                        (size.height / 2f).toInt()
                                    )
                                ) {
                                    scale(0.5f, 0.5f, Offset.Zero) {
                                        with(cds) { drawContent() }
                                    }
                                }
                            } catch (_: Exception) {
                            }
                        }
                        drawContent()
                    }
            ) {
                if (NativeHomeStore.platMenuShown &&
                    (NativeDockStore.page == "home" || NativeDockStore.page == "search" ||
                        NativeDockStore.page == "lib" || NativeDockStore.page == "set")
                ) {
                    HomePlatMenu(
                        onSelect = { id ->
                            NativeHomeStore.platMenuShown = false
                            runJsOnPage("window.__aqSetPlat&&window.__aqSetPlat('$id')")
                        },
                        onDismiss = {
                            NativeHomeStore.platMenuShown = false
                            runJsOnPage("window.__aqPlatMenuClosed&&window.__aqPlatMenuClosed()")
                        }
                    )
                }
                NativeDockRoot(
                    onTab = { p ->
                        // 3.86.63: web __aqDockGo expands a collapsed dock on any
                        // tab/side-button tap; mirror it shell-side - onDockState
                        // ignores the web's collapsed value while the native
                        // home is up, which also swallowed that tap-expand
                        NativeDockStore.collapsed = false
                        // 3.95.1：切页回原生时顺手关掉网页播放页（工具流
                        // 把它开在 WebView 里、没关会透过主页顶部透明
                        // 带漏出标题；closeNowPlaying 自带未开守卫）
                        runJsOnPage("window.__aqCloseWebPlayer&&window.__aqCloseWebPlayer()")
                        goPageNative(p)
                    },
                    onToggle = { nativePlayerToggle() },
                    onNext = { nativePlayerStep(next = true) },
                    onOpenPlayer = {
                        showNativePlayer(NativeDockStore.dark, NativeDockStore.accentHex)
                    },
                    onQueue = {
                        showNativeQueue(NativeDockStore.dark, NativeDockStore.accentHex)
                    }
                )
                NativePlayerRoot(
                    onClose = { onNativePlayerHidden() },
                    onToggle = { nativePlayerToggle() },
                    onPrev = { nativePlayerStep(next = false) },
                    onNext = { nativePlayerStep(next = true) },
                    onSeek = { pos -> nativePlayerSeek(pos) },
                    onMode = { runJsOnPage("window.__aqPlayerCmd&&window.__aqPlayerCmd('mode')") },
                    onFav = {
                        // 3.105.0：数据模式喜欢归 NativeFavs 直写存储
                        if (webDataMode) {
                            val sj = KeepAliveService.instance?.currentSongJson()
                            if (sj != null) {
                                NativePlayerStore.fav = NativeFavs.toggleSong(sj)
                            }
                        } else {
                            runJsOnPage("window.__aqPlayerCmd&&window.__aqPlayerCmd('fav')")
                        }
                    },
                    onRate = { r -> nativePlayerRate(r) },
                    onSleep = { mins, after, label -> nativePlayerSleep(mins, after, label) },
                    onQueue = { showNativeQueue(playerLastDark, playerLastAccent) },
                    onOpenWeb = {
                        NativePlayerStore.hideSignal++
                        runJsOnPage("window.__aqOpenWebPlayer&&window.__aqOpenWebPlayer()")
                    },
                    onTool = { tool ->
                        if (tool == "trans" && webDataMode && NativeLyricsEngine.owns()) {
                            // 3.101.0：译文开关归歌词引擎（网页侧已无词可翻）
                            NativeLyricsEngine.toggleTrans()
                        } else if (webDataMode) {
                            // 3.96.0：数据模式没有网页播放页可开——命令
                            // 直发：纯状态工具（跟唱等）照常生效，界面类
                            // 工具（海报墙/音效/故事/评论等）待原生化
                            runJsOnPage(
                                "window.__aqPlayerCmd&&window.__aqPlayerCmd('tool:$tool')"
                            )
                        } else {
                            NativePlayerStore.hideSignal++
                            runJsOnPage("window.__aqOpenWebPlayer&&window.__aqOpenWebPlayer()")
                            playerPollHandler.postDelayed({
                                runJsOnPage(
                                    "window.__aqPlayerCmd&&window.__aqPlayerCmd('tool:$tool')"
                                )
                            }, 750)
                        }
                    },
                    showWebBtn = !webDataMode,
                )
                NativeQueueRoot(
                    onPlay = { key -> nativeQueuePlay(key) },
                    onRemove = { key -> nativeQueueRemove(key) },
                    onMove = { key, to -> nativeQueueMove(key, to) },
                    onLoadMore = { nativeQueueEdit("loadmore", "", 0) },
                    onHidden = { syncNativeComposeVisibility() }
                )
            }
            // 3.89.0：全 App 共用歌曲操作卡（3.88.7 的搜索卡推广）——
            // 盖层最末，压住 Dock 与标题行，同网页遮罩语义
            NativeSongSheet()
            // 3.93.0：设置页六弹窗原生层（网页 1_208 起）——盖层
            // 最末，自带全屏罩压住 Dock 与标题行，设置页不再让位
            NativeSetPopups(onAction = { act, a, b -> setAction(act, a, b) })
        }
        addContentView(
            cv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        queueComposeView = cv
    }

    /** 桥入口（BaoBridge.showNativeQueue 已切主线程） */
    fun showNativeQueue(dark: Boolean, accentHex: String) {
        NativeQueueStore.dark = dark
        try {
            NativeQueueStore.accent = androidx.compose.ui.graphics.Color(
                android.graphics.Color.parseColor(accentHex)
            )
        } catch (_: Exception) {
        }
        NativeQueueStore.editMode = false
        refreshNativeQueue()
        NativeQueueStore.visible = true
        syncNativeComposeVisibility()
    }

    /** 脑状态推送时（KeepAliveService.pushSync）顺带刷新原生队列/播放页 */
    fun onBrainSyncNotify() {
        if (NativeQueueStore.visible) runOnUiThread { refreshNativeQueue() }
        if (NativePlayerStore.visible) runOnUiThread { refreshNativePlayer() }
        if (NativeDockStore.enabled) runOnUiThread { refreshNativeDock() }
    }

    /** Compose 盖层显隐:队列或播放页任一在场就 VISIBLE(两者共用一个 ComposeView) */
    private fun syncNativeComposeVisibility() {
        val v = queueComposeView ?: return
        v.visibility =
            if (NativeQueueStore.visible || NativePlayerStore.visible ||
                NativeDockStore.enabled
            ) View.VISIBLE else View.GONE
    }

    // ===== 3.82.0 原生播放页（二期）=====
    private var playerLastDark = false
    private var lastPlayerUiKey = "" // 3.84.38：播放页正在显示的歌（脑快照 uiKey）
    private var playerLastAccent = "#E4002B"
    private val playerPollHandler = Handler(Looper.getMainLooper())
    private var playerPollActive = false
    private val playerPollRunnable = object : Runnable {
        override fun run() {
            if (!playerPollActive) return
            runJsOnPage("window.__aqPlayerPush&&window.__aqPlayerPush()")
            refreshNativePlayer()
            playerPollHandler.postDelayed(this, 2000)
        }
    }

    /** 桥入口（BaoBridge.showNativePlayer 已切主线程） */
    fun showNativePlayer(dark: Boolean, accentHex: String) {
        // 3.95.1：开原生播放页前先关网页播放页（同上，没关会漏标题）
        runJsOnPage("window.__aqCloseWebPlayer&&window.__aqCloseWebPlayer()")
        playerLastDark = dark
        NativePlayerStore.pageDark = dark
        playerLastAccent = accentHex
        try {
            NativePlayerStore.accent = androidx.compose.ui.graphics.Color(
                android.graphics.Color.parseColor(accentHex)
            )
        } catch (_: Exception) {
        }
        refreshNativePlayer()
        runJsOnPage("window.__aqPlayerPush&&window.__aqPlayerPush()")
        NativePlayerStore.visible = true
        syncNativeComposeVisibility()
        try {
            WindowInsetsControllerCompat(window, window.decorView)
                .isAppearanceLightStatusBars = false
        } catch (_: Exception) {
        }
        if (!playerPollActive) {
            playerPollActive = true
            playerPollHandler.postDelayed(playerPollRunnable, 2000)
        }
        // 兜底：700ms 内播放页没合成出来（composeBeat 没跳），自动回落网页
        // 播放页，绝不让点迷你条变成没反应。3.82.1 起常驻。
        // 3.96.0：数据模式没有网页播放页可回落，此兜底停用。
        val beatBefore = NativePlayerStore.composeBeat
        uiHandler.postDelayed({
            if (!webDataMode && NativePlayerStore.visible && NativePlayerStore.composeBeat == beatBefore) {
                NativePlayerStore.visible = false
                onNativePlayerHidden()
                runJsOnPage("window.__aqOpenWebPlayer&&window.__aqOpenWebPlayer()")
            }
        }, 700)
    }

    private fun onNativePlayerHidden() {
        playerPollActive = false
        playerPollHandler.removeCallbacks(playerPollRunnable)
        try {
            WindowInsetsControllerCompat(window, window.decorView)
                .isAppearanceLightStatusBars = true
        } catch (_: Exception) {
        }
        syncNativeComposeVisibility()
    }

    private val precomputeInFlight =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun refreshNativePlayer() {
        val svc = KeepAliveService.instance ?: return
        try {
            val o = svc.playerUiSnapshot()
            NativePlayerStore.title = o.optString("title")
            NativePlayerStore.artist = o.optString("artist")
            NativePlayerStore.cover = o.optString("cover")
            NativePlayerStore.playing = o.optBoolean("playing")
            NativePlayerStore.mode = o.optString("mode", "list")
            NativePlayerStore.rate = o.optDouble("rate", 1.0).toFloat()
            NativePlayerStore.anchorPosMs = o.optLong("pos")
            NativePlayerStore.anchorAtMs = SystemClock.elapsedRealtime()
            NativePlayerStore.durMs = o.optLong("dur")
            // 3.84.38：显示的歌变了（切歌先行展示/真歌落地）→ 上一首的
            // 歌词/喜欢/音质作废，等网页推新歌的来；不然新标题下挂旧歌词
            val uiKey = o.optString("uiKey")
            if (uiKey.isNotEmpty() && uiKey != lastPlayerUiKey) {
                lastPlayerUiKey = uiKey
                NativePlayerStore.lyrics = emptyList()
                NativePlayerStore.fav = false
                NativePlayerStore.quality = ""
                // 3.101.0：歌词本地化——当前歌变了，引擎自己取词
                if (webDataMode) {
                    try { NativeLyricsEngine.onSongChanged(svc.currentSongJson()) } catch (_: Exception) {}
                    // 3.105.0：播放器杂项自给（原数据页推送字段）——喜欢/
                    // 进度条样式/故事/评论/弹幕/跟唱标记全从存储与引擎算
                    try {
                        val sj = svc.currentSongJson()
                        NativePlayerStore.fav = sj != null &&
                            AqData.favKeys.contains(AqData.keyOf(sj))
                        NativePlayerStore.seekStyle = NativeStorage.get("aq_np_seek") ?: "orbit"
                        NativePlayerStore.storyOn = NativeAi.storyOn()
                        val srcp = (sj?.optString("source") ?: "").lowercase()
                        NativePlayerStore.commentOn = srcp == "qq" || srcp == "tx" ||
                            srcp == "netease" || srcp == "wy" || srcp == "kuwo" || srcp == "kw" ||
                            srcp == "kugou" || srcp == "kg" || srcp == "migu" || srcp == "mg"
                        NativePlayerStore.dmOn = (NativeStorage.get("aq_dm_on") ?: "0") == "1"
                        val ktv = (NativeStorage.get("aq_ktv_on") ?: "0") == "1"
                        NativePlayerStore.ktvOn = ktv
                        NativeLyricsEngine.setKtvOn(ktv)
                        NativePlayerStore.npAccent =
                            androidx.compose.ui.graphics.Color(
                                android.graphics.Color.parseColor(NativeTheme.npAccentHex())
                            )
                    } catch (_: Exception) {}
                }
            }
            // 3.105.0：音质标签每拍自给（地址落地后才能推档，照网页
            // detectQualityFromUrl || 设置档 → qLabel）
            if (webDataMode) {
                try {
                    NativePlayerStore.quality = NativeTheme.playQualityLabel(
                        svc.currentPlayUrl(), svc.currentQualitySetting()
                    )
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }
        // 3.84.21:当前歌的取色/合成背景没备好就后台补预合成——
        // postTrack 只在切歌时触发,装新版后正在播的歌(或会话恢复
        // 的歌)永远等不到,开页时背景只能中途现算、一步跳变
        // (cheng 录屏:封面上下两条背景带闪动)。脑同步一到就补,
        // 点开时早已备好
        val cover = NativePlayerStore.cover
        if (cover.isNotEmpty() && CoverCache.paletteOf(cover) == null &&
            precomputeInFlight.add(cover)
        ) {
            Thread {
                try {
                    val dm = resources.displayMetrics
                    kotlinx.coroutines.runBlocking {
                        CoverCache.precompute(cover, dm.widthPixels, dm.heightPixels)
                    }
                } catch (_: Exception) {
                } finally {
                    precomputeInFlight.remove(cover)
                }
            }.start()
        }
    }

    /** 3.85.0：网页推 Dock 状态入口（桥线程→主线程，1_181 __aqDockPush） */
    /** 3.105.0：Dock 外观自给后的生效点（NativeDockSync 调用） */
    fun onNativeDockSync() {
        val wasEnabled = NativeDockStore.enabled
        NativeDockStore.enabled = true
        if (!wasEnabled) {
            try { syncNativeComposeVisibility() } catch (_: Exception) {}
        }
        try { refreshNativeDock() } catch (_: Exception) {}
    }

    /** 3.105.0：切页——数据模式归原生自己（设 page＋同步各视图），
     * 回落模式仍走网页 go() */
    fun goPageNative(p: String) {
        if (webDataMode) {
            NativeDockStore.page = p
            // 3.106.0：进资料库页时引擎补推一份最新名单
            if (p == "lib") {
                try { NativeLibEngine.push() } catch (_: Exception) {}
            }
            // 3.107.0：进设置页时引擎补推一份最新状态
            if (p == "set") {
                try { NativeSetEngine.push() } catch (_: Exception) {}
            }
            try { refreshNativeDock() } catch (_: Exception) {}
            try { syncHomeView() } catch (_: Exception) {}
            try { syncSearchView() } catch (_: Exception) {}
            try { syncLibView() } catch (_: Exception) {}
            try { syncSetView() } catch (_: Exception) {}
        } else {
            runJsOnPage("window.__aqDockGo&&window.__aqDockGo('$p')")
        }
    }

    fun onDockState(json: String) {
        runOnUiThread {
            // 3.105.0：数据模式下 Dock 全部字段已原生自给，页面推送整份忽略
            if (webDataMode) return@runOnUiThread
            try {
                val o = org.json.JSONObject(json)
                NativeDockStore.page = o.optString("page", "home")
                // 3.90.12：detail 先存原值；生效值在详情页在场期间
                // 顶住不放——网页关闭一开始就推 detail=false，若立刻
                // 生效，导航栏会在页面还没走完时半透明长回来（网页版
                // 是页面走完导航栏才回来）；释放点在 onHidden
                NativeDockStore.detailWeb = o.optBoolean("detail")
                NativeDockStore.detail = NativeDockStore.detailWeb || NativeDetailStore.rootShown
                // 3.86.0：原生主页在场时，收起由主页滚动驱动（网页主页没在滚、
                // 它推的收起值已过期），不采网页值
                if (!NativeHomeStore.visibleNow()) {
                    NativeDockStore.collapsed = o.optBoolean("collapsed")
                }
                NativeDockStore.style = o.optString("style", "liuli")
                NativeDockStore.dark = o.optBoolean("dark")
                val acc = o.optString("accent")
                if (acc.isNotEmpty()) {
                    NativeDockStore.accentHex = acc
                    try {
                        NativeDockStore.accent = androidx.compose.ui.graphics.Color(
                            android.graphics.Color.parseColor(acc)
                        )
                    } catch (_: Exception) {
                    }
                }
                val np = o.optString("npAccent")
                if (np.isNotEmpty()) {
                    try {
                        NativeDockStore.npAccent = androidx.compose.ui.graphics.Color(
                            android.graphics.Color.parseColor(np)
                        )
                    } catch (_: Exception) {
                    }
                }
                val wasEnabled = NativeDockStore.enabled
                NativeDockStore.enabled = true
                if (!wasEnabled) {
                    syncNativeComposeVisibility()
                }
                refreshNativeDock()
                syncHomeView()
                syncSearchView()
                syncLibView()
                syncSetView()
            } catch (_: Exception) {
            }
        }
    }

    private fun refreshNativeDock() {
        if (!NativeDockStore.enabled) return
        val svc = KeepAliveService.instance ?: return
        try {
            val o = svc.dockSnapshot()
            NativeDockStore.hasTrack = o.optString("title").isNotEmpty()
            NativeDockStore.title = o.optString("title")
            NativeDockStore.artist = o.optString("artist")
            NativeDockStore.cover = o.optString("cover")
            NativeDockStore.lyric = o.optString("lyric")
            NativeDockStore.playing = o.optBoolean("playing")
            NativeDockStore.rate = o.optDouble("rate", 1.0).toFloat()
            NativeDockStore.anchorPosMs = o.optLong("pos")
            NativeDockStore.anchorAtMs = SystemClock.elapsedRealtime()
            NativeDockStore.durMs = o.optLong("dur")
            // 3.85.19：Dock 的歌词（NativePlayerStore.lyrics）原先只有打开
            // 播放页时才向网页要——不点开播放页，迷你歌词永远不来（cheng
            // 报）。这里在每次脑同步时跟住当前歌：uiKey 一变就清掉上一首
            // 的歌词/喜欢/音质（与 refreshNativePlayer 同款，lastPlayerUiKey
            // 也在此跟住，onPlayerData 的 key 守卫才不会把新歌歌词误杀），
            // 并向网页补要播放页数据；歌词还没到时，后续同步再单次补要
            val uiKey = o.optString("uiKey")
            if (uiKey.isNotEmpty() && uiKey != lastPlayerUiKey) {
                lastPlayerUiKey = uiKey
                NativePlayerStore.lyrics = emptyList()
                NativePlayerStore.fav = false
                NativePlayerStore.quality = ""
                requestPlayerPushBurst()
            } else if (uiKey.isNotEmpty() &&
                NativePlayerStore.lyrics.isEmpty()
            ) {
                runJsOnPage("window.__aqPlayerPush&&window.__aqPlayerPush()")
            }
        } catch (_: Exception) {
        }
    }

    // 3.85.19：切歌后向网页要播放页数据的连发——网页歌词是异步加载的
    // （paintNow→loadLyrics），切歌瞬间要到的多半是空表，隔 1.8s 补要，
    // 共 4 次覆盖约 5.4s；网页侧 __aqPlayerPush 有 sig 去重，不重复推
    private var lyricPushLeft = 0
    private val lyricPushRetry = object : Runnable {
        override fun run() {
            runJsOnPage("window.__aqPlayerPush&&window.__aqPlayerPush()")
            if (lyricPushLeft > 0) {
                lyricPushLeft--
                playerPollHandler.postDelayed(this, 1800)
            }
        }
    }

    private fun requestPlayerPushBurst() {
        playerPollHandler.removeCallbacks(lyricPushRetry)
        lyricPushLeft = 3
        lyricPushRetry.run()
    }

    /** 3.86.0 原生主页：网页推快照（桥线程进来，切主线程落状态） */
    fun onHomeState(json: String) {
        runOnUiThread {
            NativeHomeStore.parse(json)
            if (!NativeHomeStore.enabled) {
                NativeHomeStore.enabled = true
                syncNativeComposeVisibility()
            }
            syncHomeView()
        }
    }

    /** 3.87.0 原生详情页：详情独立视图（主页视图之上、主盖层之下） */
    private var detailComposeView: ComposeView? = null

    /** 3.87.0：网页推详情快照（桥线程进来，切主线程落状态） */
    fun onDetailState(json: String) {
        runOnUiThread {
            NativeDetailStore.parse(json)
            if (NativeDetailStore.open) {
                detailComposeView?.visibility = View.VISIBLE
            }
            syncHomeView()
        }
    }

    /** 3.87.0：详情页点击回线到网页 __aqDetailAction */
    private fun detailAction(act: String, arg: String) {
        // 3.100.0：详情数据本地化接管时动作先问原生引擎
        if (NativeDetailEngine.action(act, arg)) return
        runJsOnPage("window.__aqDetailAction&&window.__aqDetailAction('$act','$arg')")
    }

    /** 3.88.0：搜索页独立视图（标题层之上、详情视图之下） */
    private var searchComposeView: ComposeView? = null

    /** 3.91.0：资料库独立视图（搜索层之上、标题层之下） */
    private var libComposeView: ComposeView? = null

    /** 3.92.0：设置页独立视图（资料库层之上、标题层之下） */
    private var setComposeView: ComposeView? = null

    // 3.92.3：设置页弹窗关闭后，原生页等网页罩淡完（约 300ms）再回来，
    // 免得罩还压着时整页一步亮起；期间有新弹窗打开则取消等待立刻让位
    private var setReshowPending = false
    private val setReshowRunnable = Runnable {
        setReshowPending = false
        syncSetView()
    }

    /** 3.88.0：网页推搜索页快照（桥线程进来，切主线程落状态） */
    fun onSearchState(json: String) {
        runOnUiThread {
            NativeSearchStore.parse(json)
            syncSearchView()
        }
    }

    /** 3.91.0：网页推资料库快照（桥线程进来，切主线程落状态） */
    fun onLibState(json: String) {
        runOnUiThread {
            NativeLibStore.parse(json)
            syncLibView()
        }
    }

    /** 3.91.0：资料库点击回线到网页 __aqLibAction */
    private fun libAction(act: String, a: String, b: String) {
        // 3.106.0：资料库归原生引擎（数据模式），回落模式仍走页面
        if (NativeLibEngine.action(act, a, b)) return
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")
        runJsOnPage(
            "window.__aqLibAction&&window.__aqLibAction(" +
                "'${esc(act)}','${esc(a)}','${esc(b)}')"
        )
    }

    /** 3.92.0：网页推设置页快照（桥线程进来，切主线程落状态）。
     * overlay 由空变非空（网页弹窗打开）时先把网页设置页滚到原生
     * 的滚动位置，弹窗背后的垫底页与原生画面对齐、不跳位 */
    fun onSetState(json: String) {
        runOnUiThread {
            val wasOverlay = NativeSetStore.overlay
            NativeSetStore.parse(json)
            // 3.93.0：popReady（网页 1_208+）时弹窗已原生化、本页
            // 不让位，下面的回位延迟与垫底对齐只服务旧网页回退。
            // 3.93.1：闸改 popCapable（能力闩）——popReady 在关弹窗
            // 的快照里必然为假（pop=null），3.93.0 因此每次关弹窗
            // 都误触回位延迟把原生页藏 300ms
            if (!NativeSetStore.popCapable &&
                wasOverlay.isNotEmpty() && NativeSetStore.overlay.isEmpty()
            ) {
                setReshowPending = true
                setComposeView?.removeCallbacks(setReshowRunnable)
                setComposeView?.postDelayed(setReshowRunnable, 300)
            }
            if (!NativeSetStore.popCapable &&
                wasOverlay.isEmpty() && NativeSetStore.overlay.isNotEmpty()
            ) {
                setReshowPending = false
                setComposeView?.removeCallbacks(setReshowRunnable)
                // 原生列表与网页 #p-set 同从标题行下缘起滚，偏移同义；
                // 3.92.1：scrollPx 是设备像素，scrollTop 按 CSS 像素计，
                // 须除以密度（3.92.0 直塞放大 3.5 倍、垫底页冲到页底）
                val y = (NativeSetStore.scrollPx /
                    resources.displayMetrics.density).toInt()
                runJsOnPage(
                    "(function(){var p=document.getElementById('p-set');" +
                        "if(p)p.scrollTop=$y;})()"
                )
            }
            syncSetView()
        }
    }

    /** 3.92.0：设置页点击回线到网页 __aqSetAction */
    private fun setAction(act: String, a: String, b: String) {
        // 3.103.0：音源测试原生化——数据模式下壳自己测，不转发页面
        if (act == "src" && b == "test" && webDataMode) {
            val idx = a.toIntOrNull() ?: -1
            if (idx >= 0 && NativeSrcTest.start(idx)) return
        }
        if (act == "srcAddLocal") {
            try {
                pickScriptFile()
            } catch (_: Exception) {
            }
            return
        }
        // 3.107.0：设置归原生引擎（数据模式），回落模式仍走页面
        if (NativeSetEngine.action(act, a, b)) return
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")
        runJsOnPage(
            "window.__aqSetAction&&window.__aqSetAction(" +
                "'${esc(act)}','${esc(a)}','${esc(b)}')"
        )
    }

    /** 3.92.0：设置页视图显隐。网页弹窗（overlay）在场时让出，
     * 弹窗与垫底页都归网页画（与 1_206 分工一致）。
     * 3.93.0：popReady（网页 1_208+）时弹窗已原生化、不再让位，
     * 让位/回位延迟只服务旧网页的回退路径。
     * 3.93.1：闸改 popCapable，理由见 onSetState */
    private fun syncSetView() {
        val sv = setComposeView ?: return
        val st = NativeSetStore
        val show = st.received && NativeDockStore.page == "set" &&
            (st.popCapable || st.overlay.isEmpty()) &&
            (st.popCapable || !setReshowPending)
        if (show) {
            if (sv.visibility != View.VISIBLE) sv.visibility = View.VISIBLE
            st.rootShown = true
        } else {
            if (sv.visibility != View.INVISIBLE) sv.visibility = View.INVISIBLE
            st.rootShown = false
        }
    }

    /** 3.91.0：资料库视图显隐。详情页开在资料库上时保持可见
     * （下拉关闭露出它，与主页 detailOverHome 同一套并集信号） */
    private fun syncLibView() {
        val lv = libComposeView ?: return
        val st = NativeLibStore
        val detailOverLib = (NativeDetailStore.open || NativeDockStore.detail) &&
            NativeDockStore.page == "lib" && st.received
        val show = (st.received && NativeDockStore.page == "lib") || detailOverLib
        if (show) {
            if (lv.visibility != View.VISIBLE) lv.visibility = View.VISIBLE
            st.rootShown = true
        } else {
            if (lv.visibility != View.INVISIBLE) lv.visibility = View.INVISIBLE
            st.rootShown = false
        }
    }

    /** 3.88.0：搜索页输入/点击回线到网页 __aqSearchAction（参数含用户
     * 输入的原文，必须转义后再拼 JS 字符串） */
    private fun searchAction(act: String, a: String, b: String) {
        // 3.98.0：原生搜索引擎接管时动作走本地（取数/解析/播放全在壳内）
        if (NativeSearchEngine.action(act, a, b)) return
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")
        runJsOnPage(
            "window.__aqSearchAction&&window.__aqSearchAction(" +
                "'${esc(act)}','${esc(a)}','${esc(b)}')"
        )
    }

    /** 3.88.0：搜索视图显隐（INVISIBLE 保住滚动与输入状态）。
     * 3.88.7：长按操作卡改原生画在总盖层上，搜索视图不再让位
     * （3.88.1 的让位逻辑连同 sheetOpen 一并废除） */
    private fun syncSearchView() {
        val sv = searchComposeView ?: return
        val show = NativeSearchStore.received && NativeDockStore.page == "search"
        if (show) {
            if (sv.visibility != View.VISIBLE) sv.visibility = View.VISIBLE
            NativeSearchStore.rootShown = true
        } else {
            if (sv.visibility != View.INVISIBLE) sv.visibility = View.INVISIBLE
            NativeSearchStore.rootShown = false
        }
    }

    /** 3.86.5：主页独立视图的显隐与位置（跟快照 rect 走；INVISIBLE 保住滚动状态） */
    private fun syncHomeView() {
        val hv = homeComposeView ?: return
        val st = NativeHomeStore
        // 3.87.0：详情页开在主页上时主页视图保持可见（下拉关闭时露出它，
        // 与网页版露出主页一致）；其录制块以 visibleNow 为门、详情期不空转
        // 3.87.2：Dock 的 detail 标记比详情快照先到（快照走 150ms 去抖时
        // 更是如此），只认快照会在两推之间把主页藏掉、露出一片空白
        // （3.87.1 实测打开详情页先白屏约 165ms）——两个信号取并集
        val detailOverHome = (NativeDetailStore.open || NativeDockStore.detail) &&
            NativeDockStore.page == "home" && st.enabled && st.rectWidthPx > 0
        if (st.visibleNow() || detailOverHome) {
            // 3.86.11：网页报的 rect 底边会伸出窗口底边外，视图照单全收则
            // LazyColumn 视口跟着出屏、底部留白大半垫在屏外——高截到窗口底
            val parentH = (hv.parent as? View)?.height?.takeIf { it > 0 }
                ?: resources.displayMetrics.heightPixels
            val targetH = minOf(
                st.rectHeightPx,
                (parentH - st.rectTopPx).coerceAtLeast(0)
            )
            val lp = hv.layoutParams
            if (lp.width != st.rectWidthPx || lp.height != targetH) {
                lp.width = st.rectWidthPx
                lp.height = targetH
                hv.layoutParams = lp
            }
            hv.x = st.rectLeftPx.toFloat()
            hv.y = st.rectTopPx.toFloat()
            if (hv.visibility != View.VISIBLE) hv.visibility = View.VISIBLE
        } else {
            if (hv.visibility != View.INVISIBLE) hv.visibility = View.INVISIBLE
        }
    }

    /** 3.86.0：原生主页点击回线——转发给网页隐藏 DOM 的真实 click */
    fun homeAction(act: String, arg: String) {
        // 3.99.0：主页数据本地化接管时先问原生引擎，未接管的动作回交网页
        if (try { NativeHomeEngine.action(act, arg) } catch (_: Exception) { false }) return
        runJsOnPage("window.__aqHomeAction&&window.__aqHomeAction('$act','$arg')")
    }

    /** 3.86.3 ⑥：网页胶囊被点（带当场 rect）→ 壳画原生站源菜单 */
    fun onHomePlatTap(x: Int, y: Int, w: Int, h: Int) {
        runOnUiThread {
            if (w > 0) {
                NativeHomeStore.menuAnchorL = x
                NativeHomeStore.menuAnchorT = y
                NativeHomeStore.menuAnchorW = w
                NativeHomeStore.menuAnchorH = h
            }
            NativeHomeStore.platMenuShown = true
        }
    }

    /** 网页 postPlayerData 入口（桥线程→主线程） */
    fun onPlayerData(json: String) {
        runOnUiThread {
            // 3.105.0：数据模式下播放器字段（喜欢/音质/进度条样式/故事/
            // 评论/弹幕/跟唱标记/歌词）全由壳自给（refreshNativePlayer
            // 按存储、脑子、歌词引擎填），页面推送整份忽略
            if (webDataMode) return@runOnUiThread
            try {
                val o = JSONObject(json)
                // 3.84.38：推送带的 key 与页面正在显示的歌对不上时
                // （先行展示期间网页还没跟上），fav/音质/歌词先不收，
                // 等网页切到同一首再推；与歌无关的字段照常收
                val pKey = o.optString("key")
                val songMatch = pKey.isEmpty() || lastPlayerUiKey.isEmpty() ||
                    pKey == lastPlayerUiKey
                if (songMatch) {
                    NativePlayerStore.fav = o.optBoolean("fav")
                    NativePlayerStore.quality = o.optString("quality")
                }
                val npAcc = o.optString("npAccent")
                if (npAcc.isNotEmpty()) {
                    try {
                        NativePlayerStore.npAccent =
                            androidx.compose.ui.graphics.Color(
                                android.graphics.Color.parseColor(npAcc)
                            )
                    } catch (_: Exception) {
                    }
                }
                val ss = o.optString("seekStyle")
                if (ss.isNotEmpty()) NativePlayerStore.seekStyle = ss
                NativePlayerStore.storyOn = o.optBoolean("storyOn")
                NativePlayerStore.commentOn = o.optBoolean("commentOn", true)
                NativePlayerStore.dmOn = o.optBoolean("dmOn")
                NativePlayerStore.ktvOn = o.optBoolean("ktvOn")
                // 3.101.0：歌词引擎接管时 transOn/lyrics 归引擎，推送的只转发 ktvOn
                val lyricsOwned = webDataMode && NativeLyricsEngine.owns()
                if (lyricsOwned) {
                    try { NativeLyricsEngine.setKtvOn(o.optBoolean("ktvOn")) } catch (_: Exception) {}
                    NativePlayerStore.transOn = NativeLyricsEngine.transOn
                } else {
                    NativePlayerStore.transOn = o.optBoolean("transOn")
                }
                val arr = if (songMatch && !lyricsOwned) o.optJSONArray("lyrics") else null
                val list = ArrayList<PlayerLine>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val l = arr.optJSONObject(i) ?: continue
                        // 3.95.0：逐字帧（网页 1_218 起带 w:[起,止,字]，
                        // 网页 parseLrc+attachKtvWords 保证每字有起止）
                        val wa = l.optJSONArray("w")
                        val wl = ArrayList<PlayerWord>()
                        if (wa != null) {
                            for (j in 0 until wa.length()) {
                                val t3 = wa.optJSONArray(j) ?: continue
                                val wx = t3.optString(2)
                                if (wx.isEmpty()) continue
                                wl.add(PlayerWord(t3.optLong(0), t3.optLong(1), wx))
                            }
                        }
                        list.add(
                            PlayerLine(l.optLong("t"), l.optString("x"), l.optString("tr"), wl)
                        )
                    }
                }
                if (!lyricsOwned) NativePlayerStore.lyrics = list
            } catch (_: Exception) {
            }
        }
    }

    private fun nativePlayerToggle() {
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_TOGGLE
        })
    }

    private fun nativePlayerStep(next: Boolean) {
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = if (next) KeepAliveService.ACTION_NEXT else KeepAliveService.ACTION_PREV
        })
        // 切歌后歌词要重推(轮询 2 秒兜底,这里提前 600ms 要一次)
        uiHandler.postDelayed({
            runJsOnPage("window.__aqPlayerPush&&window.__aqPlayerPush()")
            refreshNativePlayer()
        }, 600)
    }

    private fun nativePlayerSeek(pos: Long) {
        NativePlayerStore.anchorPosMs = pos
        NativePlayerStore.anchorAtMs = SystemClock.elapsedRealtime()
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_NATIVE_SEEK
            putExtra("pos", pos)
        })
    }

    private fun nativePlayerRate(r: Float) {
        NativePlayerStore.rate = r
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_NATIVE_RATE
            putExtra("rate", r)
        })
    }

    private fun nativePlayerSleep(mins: Int, afterTrack: Boolean, label: String) {
        NativePlayerStore.sleepLabel = label
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_BRAIN_SLEEP
            putExtra("mins", mins)
            putExtra("afterTrack", afterTrack)
        })
    }

    private fun refreshNativeQueue() {
        val snap = KeepAliveService.instance?.queueUiSnapshot() ?: return
        try {
            val arr = snap.optJSONArray("queue") ?: return
            val list = ArrayList<QItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    QItem(
                        key = o.optString("key"),
                        name = o.optString("name", "未知"),
                        artist = o.optString("artist", "—"),
                        cover = o.optString("cover")
                    )
                )
            }
            NativeQueueStore.items = list
            NativeQueueStore.curKey = snap.optString("curKey")
            NativeQueueStore.playing = snap.optBoolean("playing")
        } catch (_: Exception) {
        }
    }

    private fun nativeQueuePlay(key: String) {
        NativeQueueStore.curKey = key
        val intent = Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_BRAIN_CMD
            putExtra("cmd", "playkey")
            putExtra("key", key)
        }
        startService(intent)
        NativeQueueStore.hideSignal++
    }

    private fun nativeQueueRemove(key: String) {
        NativeQueueStore.items = NativeQueueStore.items.filterNot { it.key == key }
        nativeQueueEdit("remove", key, 0)
    }

    private fun nativeQueueMove(key: String, to: Int) {
        val cur = NativeQueueStore.items
        val from = cur.indexOfFirst { it.key == key }
        if (from >= 0 && to in cur.indices && from != to) {
            val m = cur.toMutableList()
            val it = m.removeAt(from)
            m.add(to, it)
            NativeQueueStore.items = m
        }
        nativeQueueEdit("move", key, to)
    }

    /** 队列编辑：回落模式回网页执行（它改完自会快照回脑）；
     * 3.105.0 起数据模式归原生——按脑子完整队列改完直接发快照
     * （与各引擎点播同一条 ACTION_QUEUE_SNAPSHOT 通道），curKey
     * 语义照网页 queueRemoveAt/queueMoveAt：删的不是当前歌时不变，
     * 删的正是当前歌时顺延到同位的那首，删空则停播 */
    private fun nativeQueueEdit(action: String, key: String, arg: Int) {
        if (!webDataMode) {
            val js = "window.__aqQueueEdit && window.__aqQueueEdit(" +
                org.json.JSONObject.quote(action) + "," +
                org.json.JSONObject.quote(key) + "," + arg + ")"
            runJsOnPage(js)
            return
        }
        val svc = KeepAliveService.instance ?: return
        try {
            val ui = svc.queueUiSnapshot()
            var curKey = ui.optString("curKey")
            val mode = ui.optString("mode", "list")
            val full = svc.currentQueueFull()
            val list = ArrayList<org.json.JSONObject>()
            for (i in 0 until full.length()) {
                full.optJSONObject(i)?.let { list.add(it) }
            }
            val idx = list.indexOfFirst { AqData.keyOf(it) == key }
            if (idx < 0) return
            when (action) {
                "remove" -> {
                    val removedCurrent = AqData.keyOf(list[idx]) == curKey
                    list.removeAt(idx)
                    if (removedCurrent) {
                        curKey = if (list.isEmpty()) "" else
                            AqData.keyOf(list[minOf(idx, list.size - 1)])
                    }
                }
                "move" -> {
                    val to = arg.coerceIn(0, list.size - 1)
                    if (to == idx) return
                    val it = list.removeAt(idx)
                    list.add(to, it)
                }
                else -> return
            }
            val snap = org.json.JSONObject()
                .put("v", 3)
                .put("mode", mode)
                .put("curKey", curKey)
                .put("queue", org.json.JSONArray(list))
            startService(
                android.content.Intent(this, KeepAliveService::class.java).apply {
                    setAction(KeepAliveService.ACTION_QUEUE_SNAPSHOT)
                    putExtra("json", snap.toString())
                }
            )
            if (list.isEmpty()) {
                startService(
                    android.content.Intent(this, KeepAliveService::class.java).apply {
                        setAction(KeepAliveService.ACTION_NATIVE_STOP)
                    }
                )
            }
        } catch (_: Exception) {
        }
    }
}
