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
 * 酸汤鱼音乐壳：3.108.0 起纯原生——不再加载数据页 WebView，界面/数据/
 * 播放全部由原生层与脑子（KeepAliveService）承担（历史注释保留原貌）。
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
        const val ACTION_CONTROL = "com.suantangyu.player.CONTROL"
        var instance: MainActivity? = null
            private set
    }

    /** 3.108.0：纯原生根容器（原 WebView 承载位） */
    private var rootFrame: android.widget.FrameLayout? = null
    private var lastTopCss: Int = 0
    private var lastBottomCss: Int = 0
    private var insetsReady = false
    // 3.108.0：数据模式恒真——数据页加载已删、回落模式退役；
    // 各引擎的 owns() 闸与旧分支据此恒走原生路
    @Volatile
    var webDataMode = true
    /** 网页桥（本地音乐授权文件夹回调要回调用） */
    private var baoBridge: BaoBridge? = null

    private val uiHandler = Handler(Looper.getMainLooper())

    /** 3.108.0：数据页已删——JS 通道整体退役。本函数保留签名（服务与
     * 各引擎仍有历史调用点），调用一律无操作：镜像同步类调用（__aqSync*）
     * 随页面一起消失，控制类调用（__baoCtl）在纯原生下由脑子直达。 */
    fun runJsOnPage(js: String) {
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        // 3.108.43 诊断实验：帧探针（玻璃/实底 A/B 专用，实验完撤）
        FrameProbe.install(this)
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
            NativePlayerStore.seekStyle = (NativeStorage.get("aq_np_seek") ?: "orbit").let { if (it == "glow") "wave" else it }
            val savedPlat = NativeStorage.get("aq_plat")
            if (!savedPlat.isNullOrEmpty()) NativeHomeStore.plat = savedPlat
        } catch (_: Exception) {}
        // 3.105.0：音源配置与 Dock 外观改壳自给（不再等数据页推送）
        // 3.108.2：主页几何原料先按真机度量播种（原靠 insets 监听喂，
        // 监听随后以真实系统栏值修正）——合成 rect 不再等页面/注入
        try {
            val dm = resources.displayMetrics
            NativeHomeStore.dprF = dm.density
            NativeHomeStore.screenWPx = dm.widthPixels
            NativeHomeStore.screenHPx = dm.heightPixels
            val sbRes = resources.getIdentifier("status_bar_height", "dimen", "android")
            val sbPx = if (sbRes > 0) resources.getDimensionPixelSize(sbRes) else 0
            lastTopCss = (sbPx / dm.density).toInt() + 8
            NativeHomeStore.safeTopCss = lastTopCss
            NativeHomeStore.safeBottomDp = lastBottomCss
        } catch (_: Exception) {}
        // 3.108.1：音源播种/校正/迁移与酸汤鱼脚本拉新（原数据页开机活）
        try { NativeSources.bootstrap() } catch (_: Exception) {}
        try { NativeDockSync.apply() } catch (_: Exception) {}
        // 3.106.0：资料库归原生引擎，开机先推一份
        try { NativeLibEngine.push() } catch (_: Exception) {}
        // 3.107.0：设置归原生引擎，开机先推一份
        try { NativeSetEngine.push() } catch (_: Exception) {}
        try { NativeHomeEngine.boot(this) } catch (_: Exception) {}

        // 3.108.0：纯原生——不再创建/加载数据页 WebView。根容器只做
        // 承载位（底色随主题：与原页面开机底色同语义，防露黑/露白闪）
        // 3.108.7：浅色底改页面底色 #F3F3F6（网页 --bg）——原纯白会
        // 在内容视图未覆盖的标题栏一条上露成白带（cheng 截图实证：
        // 网页标题栏底 #f3f3f5、App 纯白 #ffffff）；深色黑与网页
        // 深色 --bg #000 一致，不动
        val root = android.widget.FrameLayout(this)
        root.setBackgroundColor(
            if (NativeDockStore.dark) Color.BLACK else Color.parseColor("#F3F3F6")
        )
        rootFrame = root
        setContentView(root)
        setupNativeQueueView()

        // 桥对象保留构造：各原生引擎经 BaoBridge.instance 取本地音乐/
        // 日志/下载安装等壳能力（3.108 起不再注册为 JS 接口）
        val bridge = BaoBridge(this)
        baoBridge = bridge

        // 监听系统栏高度变化（旋转、分屏等），实时注入网页。
        // 键盘：WebView 永远全高，键盘作为系统窗口直接盖在 App 上层（导航栏被盖住是主流行为）；
        // 壳只把系统 IME 高度换算成 CSS px 灌给网页（--kb-h），弹窗居中由网页 CSS 用这个值完成。
        // 刻意不用逐帧动画回调：它在部分输入法上时有时无、采样不匀，逐帧直写拼出来的轨迹
        // 反而不如一条完整的 CSS 过渡顺滑——弹窗动画全权交给网页的一条过渡（见 --kb-h 注释）。
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val density = resources.displayMetrics.density
            // 3.86.2 ①：壳里整页比网页版高约 8 CSS px（cheng 双图实测），
            // 注入的顶部安全区 +8 对齐——标题与各页起点、主页 rect 一起下移
            lastTopCss = (bars.top / density).toInt() + 8
            lastBottomCss = (bars.bottom / density).toInt()
            // 3.86.2 ⑦：原生主页底部留白要用与网页同一个安全区值
            NativeHomeStore.safeBottomDp = lastBottomCss
            // 3.97.0：主页几何自合成的原料
            NativeHomeStore.safeTopCss = lastTopCss
            NativeHomeStore.dprF = density
            NativeHomeStore.screenWPx = resources.displayMetrics.widthPixels
            NativeHomeStore.screenHPx = resources.displayMetrics.heightPixels
            insetsReady = true
            val kbCss = (ime.bottom / density).toInt()
            // 3.85.0：键盘打开时原生 Dock 藏起
            NativeDockStore.imeOpen = kbCss > 0
            insets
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
            if (NativePosterStore.visible) {
                NativePosterStore.handleBack()
            } else if (NativeQueueStore.visible) {
                NativeQueueStore.hideSignal++
            } else if (NativeStoryStore.open) {
                NativeStoryStore.hideSignal++
            } else if (NativeCommentStore.open) {
                NativeCommentStore.hideSignal++
            } else if (NativeRoamStore.open) {
                NativeRoamStore.hideSignal++
            } else if (NativePlayerStore.visible && NativePlayerStore.lyricsFull) {
                NativePlayerStore.lyricsFull = false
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
            } else if (NativeCreateStore.dialogCount > 0) {
                NativeCreateStore.backSignal++
            } else if (NativeDockStore.page == "create" ||
                NativeDockStore.page == "radio"
            ) {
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
            } else finish()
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

    // AI 创作选文件（音色样本/上传翻唱/MIDI）：单选，回调 URI 字符串
    private var createFileCb: ((String) -> Unit)? = null
    private val createFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = createFileCb
        createFileCb = null
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        cb?.invoke(uri.toString())
    }

    fun pickCreateFile(mime: String, cb: (String) -> Unit) {
        createFileCb = cb
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        createFileLauncher.launch(intent)
    }

    // 3.90.0：换源菜单的触摸对齐上游——上游菜单没有遮罩层，卡外任何
    // 手势（点按钮、点页签、开始滑动）都直接落到页面上生效，菜单只是
    // 顺手关掉。此前壳里菜单根上铺了全屏 clickable 吞掉卡外触摸：
    // 点外面只关菜单、那一下到不了下面的按钮，滑动也被吞。
    // 改法：菜单不再拦截（见 HomePlatMenu 拆遮罩），Activity 在事件
    // 分发入口看一眼——菜单开着且按下点不在卡片、不在胶囊上，就把
    // 菜单关掉（同步通知网页），事件本身原样放行、绝不消费。
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            // 红心动效锚点：记最后一次按下坐标。必须用窗口坐标
            // ev.x/ev.y，rawX/rawY 是屏幕坐标、多了状态栏高度，
            // 动效会整体下移贴到红心上（cheng 截图实锤）
            NativeLikeFxStore.touchX = ev.x
            NativeLikeFxStore.touchY = ev.y
        }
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
    /** 3.108.26：给五个页面发玻璃补录信号（页面收到即补录一帧） */
    private fun bumpGlassTicks() {
        try {
            NativeHomeStore.glassTick++
            NativeSearchStore.glassTick++
            NativeLibStore.glassTick++
            NativeSetStore.glassTick++
            NativeDetailStore.glassTick++
        } catch (_: Exception) {
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 3.108.26：重新获焦（下拉通知栏收起/切后台回来等）时补录——
        // 失焦期间系统可能丢弃页面录图，静态页不会自己重录
        if (hasFocus) bumpGlassTicks()
    }

    override fun onResume() {
        super.onResume()
        bumpGlassTicks()
        // 3.108.0：回前台对账改全原生（原向数据页重取推送的两路已删）：
        // Dock 外观按存储重对齐、曲目快照从服务刷新一遍
        try { NativeDockSync.apply() } catch (_: Exception) {}
        if (NativeDockStore.enabled) refreshNativeDock()
        syncNativeComposeVisibility()
    }

    // ===== 3.108.51 单树：全 App 一个 ComposeView（ShellRoot）=====
    private var shellComposeView: ComposeView? = null

    private fun setupNativeQueueView() {
        // 3.108.51 单树（路线一重开）：主页/搜索/资料库/设置/标题行/
        // 详情/Dock/菜单/播放页/队列/操作卡/弹窗合进同一个 ComposeView
        // （ShellRoot），树内 zIndex 复刻旧视图栈层序（页签页 < 标题行
        // < 详情 < Dock < 播放页/队列 < 操作卡/弹窗），Dock 玻璃的 Haze
        // 采样从此在树内完成、不再跨视图。旧八视图（homeCv/searchCv/
        // libCv/setCv/headerCv/detailCv/总盖层 cv）整体退役，显隐改走
        // 各 store 的 slotShown（sync* 函数计算后写入，语义同旧
        // INVISIBLE）。逐帧录图（glassLayer/underLayer）整套删除。
        val shellCv = ComposeView(this)
        shellCv.setContent {
            ShellRoot(
                onHomeAction = { act, arg -> homeAction(act, arg) },
                onSearchAction = { act, a, b -> searchAction(act, a, b) },
                onLibAction = { act, a, b -> libAction(act, a, b) },
                onSetAction = { act, a, b -> setAction(act, a, b) },
                onDetailAction = { act, arg -> detailAction(act, arg) },
                onDockTab = { p ->
                    // 同旧总盖层里 Dock 的 onTab（3.86.63/3.95.1 两注
                    // 仍成立）：收起态点页签先展开；切页顺手关网页播放页
                    NativeDockStore.collapsed = false
                    runJsOnPage("window.__aqCloseWebPlayer&&window.__aqCloseWebPlayer()")
                    goPageNative(p)
                },
                onDockToggle = { nativePlayerToggle() },
                onDockNext = { nativePlayerStep(next = true) },
                onDockOpenPlayer = {
                    showNativePlayer(NativeDockStore.dark, NativeDockStore.accentHex)
                },
                onDockQueue = {
                    showNativeQueue(NativeDockStore.dark, NativeDockStore.accentHex)
                },
                onPlatMenuSelect = { id ->
                    NativeHomeStore.platMenuShown = false
                    setPlatNative(id)
                },
                onPlatMenuDismiss = {
                    NativeHomeStore.platMenuShown = false
                    runJsOnPage("window.__aqPlatMenuClosed&&window.__aqPlatMenuClosed()")
                },
                onPlayerClose = { onNativePlayerHidden() },
                onPlayerToggle = { nativePlayerToggle() },
                onPlayerPrev = { nativePlayerStep(next = false) },
                onPlayerNext = { nativePlayerStep(next = true) },
                onPlayerSeek = { pos -> nativePlayerSeek(pos) },
                onPlayerMode = { runJsOnPage("window.__aqPlayerCmd&&window.__aqPlayerCmd('mode')") },
                onPlayerFav = {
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
                onPlayerRate = { r -> nativePlayerRate(r) },
                onPlayerSleep = { mins, after, label -> nativePlayerSleep(mins, after, label) },
                onPlayerQuality = { nativePlayerQualityReplay() },
                onPlayerQueue = { showNativeQueue(playerLastDark, playerLastAccent) },
                onPlayerOpenWeb = {
                    NativePlayerStore.hideSignal++
                    runJsOnPage("window.__aqOpenWebPlayer&&window.__aqOpenWebPlayer()")
                },
                onPlayerTool = { tool ->
                    if (tool == "poster") {
                        refreshNativeQueue()
                        NativePosterStore.open()
                    } else if (tool == "danmaku") {
                        val on = !NativePlayerStore.dmOn
                        NativePlayerStore.dmOn = on
                        NativeStorage.set("aq_dm_on", if (on) "1" else "0")
                        if (on) {
                            android.widget.Toast.makeText(
                                this, "弹幕已开", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else if (tool == "comment") {
                        val sj = KeepAliveService.instance?.currentSongJson()
                        if (sj == null || sj.optString("name", "").isEmpty()) {
                            android.widget.Toast.makeText(
                                this, "先播放一首歌吧", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            NativeCommentStore.openWith(sj)
                        }
                    } else if (tool == "story") {
                        val sj = KeepAliveService.instance?.currentSongJson()
                        val nm = sj?.optString("name", "")?.trim() ?: ""
                        if (nm.isEmpty() || nm == "—") {
                            android.widget.Toast.makeText(
                                this, "先播放一首歌吧", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            val ar = sj?.optString("artist", "")?.ifEmpty {
                                sj.optString("singer", "")
                            } ?: ""
                            NativeStoryStore.openWith(
                                nm, ar.trim(),
                                sj?.optString("lyrics", "") ?: "",
                                sj?.optString("style", "") ?: ""
                            )
                        }
                    } else if (tool == "switchsrc" || tool == "switchplat") {
                        startService(Intent(this, KeepAliveService::class.java).apply {
                            action = KeepAliveService.ACTION_BRAIN_CMD
                            putExtra("cmd", tool)
                        })
                    } else if (tool == "ktv") {
                        // 跟唱原生化：开关归壳（照弹幕同规），存 aq_ktv_on，
                        // 歌词引擎据此跑逐字升级；逐字扫字渲染壳里已有
                        val on = !NativePlayerStore.ktvOn
                        NativePlayerStore.ktvOn = on
                        NativeStorage.set("aq_ktv_on", if (on) "1" else "0")
                        NativeLyricsEngine.setKtvOn(on)
                    } else if (tool == "rematch") {
                        NativeLyricsEngine.rematchNow()
                    } else if (tool == "trans" && webDataMode && NativeLyricsEngine.owns()) {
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
                onQueuePlay = { key -> nativeQueuePlay(key) },
                onQueueRemove = { key -> nativeQueueRemove(key) },
                onQueueMove = { key, to -> nativeQueueMove(key, to) },
                onQueueLoadMore = { nativeQueueEdit("loadmore", "", 0) },
                onQueueHidden = { syncNativeComposeVisibility() },
                onSetPopupAction = { act, a, b -> setAction(act, a, b) },
                onPosterToggle = { nativePlayerToggle() },
                onPosterSeek = { pos -> nativePlayerSeek(pos) },
                onPosterPlayKey = { key ->
                    NativeQueueStore.curKey = key
                    startService(Intent(this, KeepAliveService::class.java).apply {
                        action = KeepAliveService.ACTION_BRAIN_CMD
                        putExtra("cmd", "playkey")
                        putExtra("key", key)
                    })
                },
                showWebBtn = !webDataMode,
            )
        }
        addContentView(
            shellCv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        shellComposeView = shellCv
        NativeDetailStore.onHidden = {
            NativeDetailStore.viewShown = false
            // 3.90.12：详情页真正关完，此刻才释放 Dock 的 detail
            // 状态，导航栏的回位动画从这里开始跑（对齐网页时序）
            NativeDockStore.detail = NativeDockStore.detailWeb
        }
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

    /** 3.108.51 单树：盖层显隐已由树内 store 门控（播放页/队列各带
     * visible 门），旧独立盖层视图退役，本函数保留签名供调用点 */
    private fun syncNativeComposeVisibility() {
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
            // 十五期：关页状态栏图标跟明暗（原写死深色图标，暗色模式
            // 关页后深字压深底看不见）
            val c = WindowInsetsControllerCompat(window, window.decorView)
            c.isAppearanceLightStatusBars = !NativeDockStore.dark
            c.isAppearanceLightNavigationBars = !NativeDockStore.dark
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
            // 播放页样式每拍回填：冷启动恢复时 uiKey 可能没变，
            // 只在切歌分支里读会先显经典、切歌才沉浸（cheng 实锤）
            NativePlayerStore.npStyle = NativeStorage.get("aq_np_style") ?: "classic"
            // 杂项标记同样每拍回填：故事/评论/弹幕/跟唱/喜欢/进度样式
            // 只在切歌分支读，冷启动会缺图标、切歌才出现（cheng 实锤）
            if (webDataMode) {
                try {
                    val sj0 = svc.currentSongJson()
                    NativePlayerStore.fav = sj0 != null &&
                        AqData.favKeys.contains(AqData.keyOf(sj0))
                    NativePlayerStore.seekStyle = (NativeStorage.get("aq_np_seek") ?: "orbit").let { if (it == "glow") "wave" else it }
                    NativePlayerStore.storyOn = NativeAi.storyOn()
                    val srcp0 = (sj0?.optString("source") ?: "").lowercase()
                    NativePlayerStore.commentOn = srcp0 == "qq" || srcp0 == "tx" ||
                        srcp0 == "netease" || srcp0 == "wy" || srcp0 == "kuwo" || srcp0 == "kw" ||
                        srcp0 == "kugou" || srcp0 == "kg" || srcp0 == "migu" || srcp0 == "mg"
                    NativePlayerStore.dmOn = (NativeStorage.get("aq_dm_on") ?: "0") == "1"
                    val ktv0 = (NativeStorage.get("aq_ktv_on") ?: "0") == "1"
                    NativePlayerStore.ktvOn = ktv0
                    NativeLyricsEngine.setKtvOn(ktv0)
                    NativePlayerStore.npAccent =
                        androidx.compose.ui.graphics.Color(
                            android.graphics.Color.parseColor(NativeTheme.npAccentHex())
                        )
                } catch (_: Exception) {}
            }
            val uiKey = o.optString("uiKey")
            if (uiKey.isNotEmpty()) NativePlayerStore.songKey = uiKey
            if (uiKey.isNotEmpty() && uiKey != lastPlayerUiKey) {
                lastPlayerUiKey = uiKey
                NativePlayerStore.lyrics = emptyList()
                NativePlayerStore.fav = false
                NativePlayerStore.quality = ""
                // 3.101.0：歌词本地化——当前歌变了，引擎自己取词
                if (webDataMode) {
                    try { NativeLyricsEngine.onSongChanged(svc.songJsonForKey(uiKey)) } catch (_: Exception) {}
                    // 3.105.0：播放器杂项自给（原数据页推送字段）——喜欢/
                    // 进度条样式/故事/评论/弹幕/跟唱标记全从存储与引擎算
                    try {
                        val sj = svc.currentSongJson()
                        NativePlayerStore.fav = sj != null &&
                            AqData.favKeys.contains(AqData.keyOf(sj))
                        NativePlayerStore.seekStyle = (NativeStorage.get("aq_np_seek") ?: "orbit").let { if (it == "glow") "wave" else it }
                        NativePlayerStore.storyOn = NativeAi.storyOn()
                        val srcp = (sj?.optString("source") ?: "").lowercase()
                        NativePlayerStore.commentOn = srcp == "qq" || srcp == "tx" ||
                            srcp == "netease" || srcp == "wy" || srcp == "kuwo" || srcp == "kw" ||
                            srcp == "kugou" || srcp == "kg" || srcp == "migu" || srcp == "mg"
                        NativePlayerStore.dmOn = (NativeStorage.get("aq_dm_on") ?: "0") == "1"
                        NativePlayerStore.npStyle = NativeStorage.get("aq_np_style") ?: "classic"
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
        // 十五期：根底色随明暗跟随。原只开机定一次，暗→浅后标题栏
        // 透明带露黑底（cheng 截图：浅色模式标题栏黑、深字看不见）；
        // 状态栏图标同跟（播放页在场时它自己管，不抢）
        try {
            rootFrame?.setBackgroundColor(
                if (NativeDockStore.dark) Color.BLACK else Color.parseColor("#F3F3F6")
            )
            if (!NativePlayerStore.visible) {
                val c = WindowInsetsControllerCompat(window, window.decorView)
                c.isAppearanceLightStatusBars = !NativeDockStore.dark
                c.isAppearanceLightNavigationBars = !NativeDockStore.dark
            }
            // 十五期：播放页三卡（漫游/评论/故事）的 pageDark 跟随
            // 明暗，开着播放页跨点翻了三卡一起翻（原只开页时定一次）
            NativePlayerStore.pageDark = NativeDockStore.dark
        } catch (_: Exception) {
        }
        val wasEnabled = NativeDockStore.enabled
        NativeDockStore.enabled = true
        if (!wasEnabled) {
            try { syncNativeComposeVisibility() } catch (_: Exception) {}
        }
        try { refreshNativeDock() } catch (_: Exception) {}
    }

    /** 3.105.0：切页——数据模式归原生自己（设 page＋同步各视图），
     * 回落模式仍走网页 go() */
    /** 3.108.4：平台切换归原生（原网页 __aqSetPlat）：落盘 aq_plat、
     * 同步主页 store 并通知主页/搜索引擎按新站重拉（照收割顺序） */
    fun setPlatNative(id: String) {
        if (id.isEmpty() || NativeHomeStore.plat == id) return
        NativeHomeStore.plat = id
        try { NativeStorage.set("aq_plat", id) } catch (_: Exception) {}
        try { NativeSearchEngine.onPlatformChanged() } catch (_: Exception) {}
        try { NativeHomeEngine.onPlatformChanged() } catch (_: Exception) {}
    }

    fun goPageNative(p: String) {
        if (webDataMode) {
            NativeDockStore.page = p
            // 3.108.26：先给目标页发补录信号，让它露面首帧就补录，
            // Dock 换源时录图尽量已到位（差的那一帧由 Dock 垫图兜）
            try {
                when (p) {
                    "home" -> NativeHomeStore.glassTick++
                    "search" -> NativeSearchStore.glassTick++
                    "lib" -> NativeLibStore.glassTick++
                    "set" -> NativeSetStore.glassTick++
                }
            } catch (_: Exception) {
            }
            // 3.106.0：进资料库页时引擎补推一份最新名单
            if (p == "lib") {
                try { NativeLibEngine.push() } catch (_: Exception) {}
            }
            // 3.107.0：进设置页时引擎补推一份最新状态
            if (p == "set") {
                try { NativeSetEngine.push() } catch (_: Exception) {}
            }
            // 3.108.2：进搜索页时引擎补第一份快照（原靠数据页开机推送）
            if (p == "search") {
                try { NativeSearchEngine.ensureStarted() } catch (_: Exception) {}
            }
            try { refreshNativeDock() } catch (_: Exception) {}
            try { syncHomeView() } catch (_: Exception) {}
            try { syncSearchView() } catch (_: Exception) {}
            try { syncLibView() } catch (_: Exception) {}
            try { syncSetView() } catch (_: Exception) {}
            try { syncCreateView() } catch (_: Exception) {}
            try { syncRadioView() } catch (_: Exception) {}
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
                syncCreateView()
                syncRadioView()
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
            NativeDockStore.intent = o.optBoolean("pwr", o.optBoolean("playing"))
            NativeDockStore.trackKey = o.optString("uiKey")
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
            if (uiKey.isNotEmpty()) NativePlayerStore.songKey = uiKey
            if (uiKey.isNotEmpty() && uiKey != lastPlayerUiKey) {
                lastPlayerUiKey = uiKey
                NativePlayerStore.lyrics = emptyList()
                NativePlayerStore.fav = false
                NativePlayerStore.quality = ""
                // 3.108.22：歌词全灭根因——本函数在每次脑同步时先于
                // refreshNativePlayer 抢走 lastPlayerUiKey，播放页那边的
                // uiKey 守卫永远等不到变化，onSongChanged 自 3.101 起
                // 从未触发过。触发点搬到这里（常驻路径，不依赖播放页
                // 是否打开）。
                if (webDataMode) {
                    try { NativeLyricsEngine.onSongChanged(svc.songJsonForKey(uiKey)) } catch (_: Exception) {}
                }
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

    /** 3.108.2：原生主页引擎推送落点（原 onHomeState 的壳侧职责：
     * 首推点亮 enabled 并同步主页视图显隐/尺寸） */
    fun onNativeHomePush() {
        runOnUiThread {
            if (!NativeHomeStore.enabled) {
                NativeHomeStore.enabled = true
                syncNativeComposeVisibility()
            }
            syncHomeView()
        }
    }

    /** 3.108.3：原生搜索引擎推送落点（原 onSearchState 的壳侧职责：
     * 快照落盘后同步搜索视图显隐——进页 kick 的推送是异步落盘，
     * goPageNative 里紧跟的 sync 跑在它之前，必须由推送自己补） */
    fun onNativeSearchPush() {
        runOnUiThread { syncSearchView() }
    }

    /** 3.108.2：原生详情引擎推送落点（原 onDetailState 的壳侧职责） */
    fun onNativeDetailPush() {
        runOnUiThread {
            if (NativeDetailStore.open) {
                NativeDetailStore.viewShown = true
            }
            syncHomeView()
        }
    }

    /** 3.87.0：网页推详情快照（桥线程进来，切主线程落状态） */
    fun onDetailState(json: String) {
        runOnUiThread {
            NativeDetailStore.parse(json)
            if (NativeDetailStore.open) {
                NativeDetailStore.viewShown = true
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
                uiHandler.removeCallbacks(setReshowRunnable)
                uiHandler.postDelayed(setReshowRunnable, 300)
            }
            if (!NativeSetStore.popCapable &&
                wasOverlay.isEmpty() && NativeSetStore.overlay.isNotEmpty()
            ) {
                setReshowPending = false
                uiHandler.removeCallbacks(setReshowRunnable)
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
        val st = NativeSetStore
        val show = st.received && NativeDockStore.page == "set" &&
            (st.popCapable || st.overlay.isEmpty()) &&
            (st.popCapable || !setReshowPending)
        // 3.108.51 单树：显隐改写槽位状态（旧版在此切独立视图 visibility）
        st.slotShown = show
        st.rootShown = show
    }

    /** 3.91.0：资料库视图显隐。详情页开在资料库上时保持可见
     * （下拉关闭露出它，与主页 detailOverHome 同一套并集信号） */
    private fun syncLibView() {
        val st = NativeLibStore
        val detailOverLib = (NativeDetailStore.open || NativeDockStore.detail) &&
            NativeDockStore.page == "lib" && st.received
        val show = (st.received && NativeDockStore.page == "lib") || detailOverLib
        // 3.108.51 单树：显隐改写槽位状态（旧版在此切独立视图 visibility）
        st.slotShown = show
        st.rootShown = show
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
        val show = NativeSearchStore.received && NativeDockStore.page == "search"
        // 3.108.51 单树：显隐改写槽位状态（旧版在此切独立视图 visibility）
        NativeSearchStore.slotShown = show
        NativeSearchStore.rootShown = show
    }

    /** AI 创作页显隐：纯原生页，只看页签 */
    private fun syncCreateView() {
        NativeCreateStore.slotShown = NativeDockStore.page == "create"
    }

    /** 电台页显隐：纯原生页，只看页签 */
    private fun syncRadioView() {
        NativeRadioStore.slotShown = NativeDockStore.page == "radio"
    }

    /** 3.86.5：主页独立视图的显隐与位置（跟快照 rect 走；INVISIBLE 保住滚动状态） */
    private fun syncHomeView() {
        val st = NativeHomeStore
        // 3.87.0：详情页开在主页上时主页保持可见（下拉关闭时露出它，
        // 与网页版露出主页一致）
        // 3.87.2：Dock 的 detail 标记比详情快照先到（快照走 150ms 去抖时
        // 更是如此），只认快照会在两推之间把主页藏掉、露出一片空白
        // （3.87.1 实测打开详情页先白屏约 165ms）——两个信号取并集
        val detailOverHome = (NativeDetailStore.open || NativeDockStore.detail) &&
            NativeDockStore.page == "home" && st.enabled && st.rectWidthPx > 0
        // 3.108.51 单树：显隐改写槽位状态；槽位几何（rect 定位＋3.86.11 的
        // 高截窗口底）由 ShellRoot 的主页槽直接读 rect 状态完成
        st.slotShown = st.visibleNow() || detailOverHome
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
                // 跟唱原生化：引擎接管时开关归壳存储，网页推送的旧值不覆盖
                val lyricsOwned = webDataMode && NativeLyricsEngine.owns()
                if (lyricsOwned) {
                    val ktv = (NativeStorage.get("aq_ktv_on") ?: "0") == "1"
                    NativePlayerStore.ktvOn = ktv
                    try { NativeLyricsEngine.setKtvOn(ktv) } catch (_: Exception) {}
                    NativePlayerStore.transOn = NativeLyricsEngine.transOn
                } else {
                    NativePlayerStore.ktvOn = o.optBoolean("ktvOn")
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

    // 音质切换后照网页版重播当前歌（新档位立即生效）；
    // aq_q 已由播放页写入并通知 NativeSources 刷新脑配置
    private fun nativePlayerQualityReplay() {
        val snap = KeepAliveService.instance?.queueUiSnapshot() ?: return
        val key = snap.optString("curKey")
        if (key.isEmpty()) return
        startService(Intent(this, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_BRAIN_CMD
            putExtra("cmd", "playkey")
            putExtra("key", key)
            // 强制重播：同键已在播捷径会吞掉普通 playkey
            putExtra("force", true)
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
                        cover = o.optString("cover"),
                        album = o.optString("album")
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
