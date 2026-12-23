package com.suantangyu.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/** 3.80.0 原生队列（一期试点）：数据由 MainActivity 从脑快照灌入，
 * 命令经 MainActivity 的回调出去（播歌走脑、编辑走网页钩子）。 */
data class QItem(val key: String, val name: String, val artist: String, val cover: String, val album: String = "")

object NativeQueueStore {
    var visible by mutableStateOf(false)
    var items by mutableStateOf<List<QItem>>(emptyList())
    var curKey by mutableStateOf("")
    var playing by mutableStateOf(false)
    var dark by mutableStateOf(false)
    var accent by mutableStateOf(Color(0xFFE4002B))
    var editMode by mutableStateOf(false)
    var hideSignal by mutableStateOf(0)
}

/** 海报墙封面小档位（五期，移植 myMusic CoverSizes.coverUrlAt，档位
 *  240/480/800）：各平台尺寸段规则为 myMusic 2026-10-29 真实封面逐档
 *  实测结论——酷狗 /尺寸/日期/ 三档都有；QQ 只有 150/300/500/800 按
 *  300/500/800 取；网易原图几 MB，加 param=240y240 类参数三档都有；
 *  酷我 120–1000 各档都有；JOOX 只有 100/300/500/640/1000 按
 *  300/500/1000 取；汽水任意尺寸、tplv png 换 jpg；Apple 任意尺寸。
 *  适配：咱们 QQ 封面有 T001（歌手）/T002（专辑）两种，规则扩到
 *  T00[12]；其余平台（咪咕等）无统一尺寸段，原样返回 */
fun coverUrlAt(url: String, px: Int): String {
    if (url.isBlank() || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:"))) return url
    val tier = intArrayOf(240, 480, 800).firstOrNull { it >= px } ?: 800
    if (url.contains("{size}") && KUGOU_HOST.containsMatchIn(url))
        return url.replace("{size}", tier.toString())
    QQ_SIZE.find(url)?.let { m ->
        val size = when (tier) { 240 -> 300; 480 -> 500; else -> 800 }
        return url.replaceRange(m.groups[1]!!.range, "${size}x$size")
    }
    if (KUGOU_HOST.containsMatchIn(url)) {
        val m = KUGOU_SIZE.find(url) ?: return url
        return url.replaceRange(m.groups[1]!!.range, tier.toString())
    }
    KUWO_SIZE.find(url)?.let { m ->
        return url.replaceRange(m.groups[1]!!.range, tier.toString())
    }
    if (NETEASE_HOST.containsMatchIn(url)) {
        val param = "param=${tier}y$tier"
        NETEASE_PARAM.find(url)?.let { m ->
            return url.replaceRange(m.groups[1]!!.range, param)
        }
        val hash = url.indexOf('#')
        val head = if (hash >= 0) url.substring(0, hash) else url
        val tail = if (hash >= 0) url.substring(hash) else ""
        val joiner = when {
            !head.contains('?') -> "?"
            head.endsWith('?') || head.endsWith('&') -> ""
            else -> "&"
        }
        return head + joiner + param + tail
    }
    JOOX_SIZE.find(url)?.let { m ->
        val size = when (tier) { 240 -> 300; 480 -> 500; else -> 1000 }
        return url.replaceRange(m.groups[1]!!.range, size.toString())
    }
    SODA_TPLV.find(url)?.let { m ->
        return url.replaceRange(m.range, "${m.groupValues[1]}-resize:$tier:$tier.jpg")
    }
    SODA_C5.find(url)?.let { m ->
        return url.replaceRange(m.groups[1]!!.range, "${tier}x$tier")
    }
    APPLE_SIZE.find(url)?.let { m ->
        return url.replaceRange(m.groups[1]!!.range, "${tier}x$tier")
    }
    return url
}

private val KUGOU_HOST = Regex("""^https?://[^/]*(kugou\.com|kgimg\.com)/""", RegexOption.IGNORE_CASE)
private val KUGOU_SIZE = Regex("""/(\d{2,4})/\d{8}/""")
private val QQ_SIZE = Regex("""y\.gtimg\.cn/music/photo_new/T00[12]R(\d+x\d+)M000""", RegexOption.IGNORE_CASE)
private val KUWO_SIZE = Regex("""kuwo\.cn/star/albumcover/(\d+)/""", RegexOption.IGNORE_CASE)
private val NETEASE_HOST = Regex("""^https?://[^/]*music\.126\.net/""", RegexOption.IGNORE_CASE)
private val NETEASE_PARAM = Regex("""[?&](param=\d+y\d+)""")
private val JOOX_SIZE = Regex("""image\.joox\.com/JOOXcover/.+/(\d+)$""", RegexOption.IGNORE_CASE)
private val SODA_TPLV = Regex("""(~tplv-[\w-]+?)-resize:\d+:\d+\.(png|jpe?g|webp)$""")
private val SODA_C5 = Regex("""~c5_(\d+x\d+)\.(png|jpe?g|webp)$""")
private val APPLE_SIZE = Regex("""mzstatic\.com/image/thumb/.+/(\d+x\d+)bb\.(jpg|png|webp)$""", RegexOption.IGNORE_CASE)

object CoverCache {
    private val cache = LruCache<String, Bitmap>(100)

    fun get(url: String): Bitmap? = cache.get(url)

    /** 十五期：本地导入封面是 data URI（抠图缓存），此前只认 http
     *  全界面占位；data: 直接解码，本地图已压到 256px 不再采样 */
    private fun dataBytes(url: String): ByteArray? = try {
        if (url.startsWith("asset:")) {
            MainActivity.instance?.assets?.open(url.removePrefix("asset:"))
                ?.use { it.readBytes() }
        } else {
        val dataUri = if (url.startsWith("localcover:")) {
            BaoBridge.instance?.computeLocalCoverDataUri(
                url.removePrefix("localcover:")
            ) ?: ""
        } else url
        val comma = dataUri.indexOf(',')
        if (comma < 0) null
        else android.util.Base64.decode(dataUri.substring(comma + 1), android.util.Base64.DEFAULT)
        }
    } catch (_: Exception) {
        null
    }

    private fun decodeDataUri(url: String): Bitmap? =
        dataBytes(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    suspend fun load(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        cache.get(url)?.let { return it }
        if ((url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:"))) {
            val bmp = withContext(Dispatchers.IO) { decodeDataUri(url) }
            if (bmp != null) cache.put(url, bmp)
            return bmp
        }
        val bmp = withContext(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                conn.inputStream.use { ins ->
                    val bytes = ins.readBytes()
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                }
            } catch (e: Exception) {
                null
            }
        }
        if (bmp != null) cache.put(url, bmp)
        return bmp
    }

    /** 全分辨率版(3.87.3):load() 的 inSampleSize=2 是给小图省内存的,
     * 详情页 hero/墙要铺满整屏、半分辨率拉伸出发糊发毛(cheng 报背景
     * 不丝滑,实测清晰度差一倍)。键加 |full 后缀独立缓存,只给大图用 */
    suspend fun loadFull(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|full"
        cache.get(key)?.let { return it }
        if ((url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:"))) {
            val bmp = withContext(Dispatchers.IO) { decodeDataUri(url) }
            if (bmp != null) cache.put(key, bmp)
            return bmp
        }
        val bmp = withContext(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                conn.inputStream.use { ins ->
                    val bytes = ins.readBytes()
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } catch (e: Exception) {
                null
            }
        }
        if (bmp != null) cache.put(key, bmp)
        return bmp
    }

    /** 低清版(24px):给播放页氛围底当模糊源,键加 |tiny 后缀独立缓存 */
    suspend fun loadTiny(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|tiny"
        cache.get(key)?.let { return it }
        val full = load(url) ?: return null
        val tiny = try {
            Bitmap.createScaledBitmap(full, 24, 24, true)
        } catch (_: Exception) {
            full
        }
        cache.put(key, tiny)
        return tiny
    }

    /** 强模糊版(3.84.9 按网页 .np-bg 几何重做):网页背景图是封面
     *  以 145% 尺寸居中、object-fit:cover 铺放,屏幕实际只看到封面
     *  的中央窗(x 34.5%–65.5%、y 15.5%–84.5%),位置对位置对应。
     *  这里取含模糊外溢的窗口(x 28.5%–71.5%、y 9.5%–90.5%)逐块
     *  面积平均到 9x8(面积平均而非采样缩放,防亮笔画成白斑——
     *  3.84.4 教训),再裁出可见窗约 7x6 直接返回,绘制时拉满全屏。
     *  糊度由 21 首网页版截图离线全栈模拟拟合(条带均差 8.2);
     *  键加 |blur 后缀独立缓存 */
    suspend fun loadBlurred(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|blur"
        cache.get(key)?.let { return it }
        val full = load(url) ?: return null
        val blurred = blurFrom(full)
        cache.put(key, blurred)
        return blurred
    }

    private fun blurFrom(full: Bitmap): Bitmap {
        return try {
            val wx0 = (full.width * 0.285f).toInt()
            val wx1 = (full.width * 0.715f).toInt()
            val wy0 = (full.height * 0.095f).toInt()
            val wy1 = (full.height * 0.905f).toInt()
            val ww = wx1 - wx0
            val wh = wy1 - wy0
            val tw = 9
            val th = 8
            val px = IntArray(full.width * full.height)
            full.getPixels(px, 0, full.width, 0, 0, full.width, full.height)
            val small = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            for (oy in 0 until th) {
                val y0 = wy0 + oy * wh / th
                val y1 = maxOf(y0 + 1, wy0 + (oy + 1) * wh / th)
                for (ox in 0 until tw) {
                    val x0 = wx0 + ox * ww / tw
                    val x1 = maxOf(x0 + 1, wx0 + (ox + 1) * ww / tw)
                    var r = 0L; var g = 0L; var b = 0L; var n = 0L
                    for (yy in y0 until y1) {
                        var idx = yy * full.width + x0
                        for (xx in x0 until x1) {
                            val c = px[idx++]
                            r += (c shr 16) and 0xFF
                            g += (c shr 8) and 0xFF
                            b += c and 0xFF
                            n++
                        }
                    }
                    small.setPixel(
                        ox, oy,
                        android.graphics.Color.rgb(
                            (r / n).toInt(), (g / n).toInt(), (b / n).toInt()
                        )
                    )
                }
            }
            // 裁可见窗:外溢占窗口宽 0.06/0.43、高 0.06/0.81
            val sx = Math.round(tw * 0.06f / 0.43f)
            val sy = Math.round(th * 0.06f / 0.81f)
            Bitmap.createBitmap(small, sx, sy, tw - 2 * sx, th - 2 * sy)
        } catch (_: Exception) {
            full
        }
    }

    /** 海报墙瓷砖版（四期）：单独缓存按 KB 计，不挤共用 100 条；
     *  瓷砖约 96–200dp，目标边长约 320px，先读尺寸算 inSampleSize
     *  再精确缩，不拉原图全解码；键加 |tile 后缀，不影响播放页清晰度。
     *  容量下限 32MB，开墙预取前按队列去重封面数动态调整（见下） */
    private val tileCache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            // 九期硬件位图 byteCount 可能少报，按 w*h*4 兜底计账
            maxOf(1, maxOf(value.byteCount, value.width * value.height * 4) / 1024)
    }

    /** 闪烁修复：跨格瓷砖 remount 同步查 tileCache，查不到先画深色底
     *  黑一帧。旧固定 32MB 装不下 75 首瓷砖图（400px 约 625KB/张，
     *  合计约 47MB），预取完即淘汰。开墙预取前按当前队列去重封面数
     *  定容量：每封面 700KB（瓷砖 625KB + 模糊/氛围小图余量）
     *  + 16MB 焦点卡大图余量（800px 约 2.5MB/张，约 6 张），
     *  下限 32MB、上限 128MB（约装 163 张去重封面）。
     *  LruCache.resize 扩容不丢现有命中；缩容只按 LRU 淘汰最旧
     *  （旧歌单图自然淘汰），最近用过的保留。瓷砖图是硬件位图
     *  （GPU 侧、不占 Java 堆），卡图/模糊为软件位图但总量被
     *  128MB 上限封顶，且只在预取/点选时按需分配，OOM 风险可控 */
    fun resizeTileCacheForQueue(distinctCovers: Int) {
        val wantKb = (distinctCovers * 700 + 16 * 1024)
            .coerceIn(32 * 1024, 128 * 1024)
        if (tileCache.maxSize() != wantKb) tileCache.resize(wantKb)
    }

    fun tileOf(url: String): Bitmap? = tileCache.get("$url|tile")
    fun cardOf(url: String): Bitmap? = tileCache.get("$url|card")
    fun posterBlurOf(url: String): Bitmap? = tileCache.get("$url|pblur")
    fun posterAmbOf(url: String): Bitmap? = tileCache.get("$url|pamb")

    /** 六期：同一封面只下一次——同 key 并发请求（预取/瓷砖多份拷贝/
     *  焦点卡）合并到同一个 Deferred，先到者执行、后来者等结果。
     *  执行段 NonCancellable：先到者所在组合先退场也不掐断下载，
     *  等结果的人和缓存都拿到图 */
    private val inFlight = HashMap<String, CompletableDeferred<Bitmap?>>()

    private suspend fun merged(key: String, block: suspend () -> Bitmap?): Bitmap? {
        val (deferred, owner) = synchronized(inFlight) {
            val existing = inFlight[key]
            if (existing != null) existing to false
            else {
                val d = CompletableDeferred<Bitmap?>()
                inFlight[key] = d
                d to true
            }
        }
        if (!owner) return deferred.await()
        try {
            val bmp = withContext(NonCancellable) { block() }
            deferred.complete(bmp)
            return bmp
        } catch (e: Exception) {
            deferred.complete(null)
            return null
        } finally {
            synchronized(inFlight) { inFlight.remove(key) }
        }
    }

    /** 海报墙磁盘缓存（五期）：cacheDir/poster_covers，文件名=取图地址
     *  SHA-256，存原始字节；上限 64MB，超了按修改时间删最旧的。
     *  冷启动开墙直接读本地，不再全量重拉；只给瓷砖/焦点卡用，
     *  不碰播放页/详情共用缓存 */
    private fun diskFile(fetchUrl: String): java.io.File? {
        val ctx = MainActivity.instance ?: return null
        val dir = java.io.File(ctx.cacheDir, "poster_covers")
        if (!dir.exists()) dir.mkdirs()
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(fetchUrl.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return java.io.File(dir, hash)
    }

    private fun diskTrim(dir: java.io.File) {
        try {
            val files = dir.listFiles() ?: return
            var total = files.sumOf { it.length() }
            if (total <= 64L * 1024 * 1024) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= 48L * 1024 * 1024) break
                total -= f.length()
                f.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchBytes(fetchUrl: String): ByteArray? = try {
        val conn = URL(fetchUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
        conn.inputStream.use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    /** 取图：先磁盘、后网络；小档位地址失败回退原地址（规则对不上
     *  的平台不至于黑图）；下到写磁盘 */
    private fun fetchCoverBytes(url: String, px: Int): ByteArray? {
        if ((url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:"))) return dataBytes(url)
        val tierUrl = coverUrlAt(url, px)
        val file = diskFile(tierUrl)
        if (file != null && file.exists() && file.length() > 0) {
            try {
                file.setLastModified(System.currentTimeMillis())
                return file.readBytes()
            } catch (_: Exception) {
            }
        }
        var bytes = fetchBytes(tierUrl)
        if (bytes == null && tierUrl != url) bytes = fetchBytes(url)
        if (bytes != null && file != null) {
            try {
                // 六期：临时文件名带纳秒+线程 id，同图并发写不撞名
                val tmp = java.io.File(
                    file.parentFile,
                    file.name + "." + System.nanoTime() + "." +
                        Thread.currentThread().id + ".tmp"
                )
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) tmp.delete()
                diskTrim(file.parentFile!!)
            } catch (_: Exception) {
            }
        }
        return bytes
    }

    /** hardware=true 只给瓷砖图（九期）：解码成硬件位图，绘制走 GPU
     *  纹理不占软件堆；瓷砖图只进 Image，无读像素路径（卡图/模糊/
     *  取色仍软件位图）。需精确缩小时先软件解码缩放再 copy 成硬件
     *  （硬件位图不能作软件 Canvas 的源）。minSdk 26，HARDWARE 可用 */
    private fun decodeCapped(
        bytes: ByteArray, cap: Int, hardware: Boolean = false
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= cap &&
            bounds.outHeight / (sample * 2) >= cap
        ) sample *= 2
        val needScale = maxOf(bounds.outWidth, bounds.outHeight) / sample > cap + 40
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            if (hardware && !needScale) {
                inPreferredConfig = Bitmap.Config.HARDWARE
            }
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: return null
        if (maxOf(decoded.width, decoded.height) > cap + 40) {
            val f = cap.toFloat() / maxOf(decoded.width, decoded.height)
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                maxOf(1, (decoded.width * f).toInt()),
                maxOf(1, (decoded.height * f).toInt()), true
            )
            return if (hardware) {
                scaled.copy(Bitmap.Config.HARDWARE, false) ?: scaled
            } else scaled
        }
        return decoded
    }

    /** 瓷砖图：480 档小图（瓷砖 96–200dp，物理像素约 340–700，
     *  480 档够清晰且只有几十 KB），解码封顶 400px */
    suspend fun loadTile(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|tile"
        tileCache.get(key)?.let { return it }
        return merged(key) {
            tileCache.get(key) ?: withContext(Dispatchers.IO) {
                fetchCoverBytes(url, 480)?.let { decodeCapped(it, 400, hardware = true) }
            }?.also { tileCache.put(key, it) }
        }
    }

    /** 八期：海报墙氛围底预合成——饱和 1.2 + 压暗 0.4 烘进像素，
     *  绘制时不再逐帧套 ColorMatrix；源图与焦点卡共用 pblur 小图 */
    suspend fun loadPosterAmb(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|pamb"
        tileCache.get(key)?.let { return it }
        return merged(key) {
            tileCache.get(key) ?: loadPosterBlurred(url)?.let { src ->
                withContext(Dispatchers.IO) {
                    try {
                        val out = Bitmap.createBitmap(
                            src.width, src.height, Bitmap.Config.ARGB_8888
                        )
                        val cm = android.graphics.ColorMatrix()
                        cm.setSaturation(1.2f)
                        cm.postConcat(
                            android.graphics.ColorMatrix(
                                floatArrayOf(
                                    0.4f, 0f, 0f, 0f, 0f,
                                    0f, 0.4f, 0f, 0f, 0f,
                                    0f, 0f, 0.4f, 0f, 0f,
                                    0f, 0f, 0f, 1f, 0f
                                )
                            )
                        )
                        val paint = android.graphics.Paint().apply {
                            colorFilter = android.graphics.ColorMatrixColorFilter(cm)
                        }
                        android.graphics.Canvas(out).drawBitmap(src, 0f, 0f, paint)
                        out
                    } catch (_: Exception) {
                        src
                    }
                }
            }?.also { tileCache.put(key, it) }
        }
    }

    /** 焦点卡大图：800 档，解码封顶 800px，同走磁盘缓存 */
    suspend fun loadCard(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|card"
        tileCache.get(key)?.let { return it }
        return merged(key) {
            tileCache.get(key) ?: withContext(Dispatchers.IO) {
                fetchCoverBytes(url, 800)?.let { decodeCapped(it, 800) }
            }?.also { tileCache.put(key, it) }
        }
    }

    /** 海报墙模糊图（六期）：放大卡底 + 墙氛围底。结果只有 7x6 左右，
     *  源图取 240 小档走磁盘缓存即可，不再下原图（播放页 loadBlurred
     *  不动）；几何与 loadBlurred 同一套 blurFrom */
    suspend fun loadPosterBlurred(url: String): Bitmap? {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return null
        val key = "$url|pblur"
        tileCache.get(key)?.let { return it }
        return merged(key) {
            tileCache.get(key) ?: withContext(Dispatchers.IO) {
                fetchCoverBytes(url, 240)?.let { decodeCapped(it, 320) }
                    ?.let { blurFrom(it) }
            }?.also { tileCache.put(key, it) }
        }
    }

    // ===== 3.84.18 切歌预合成:取色与浅底合成背景 =====
    private val paletteCache = LruCache<String, CoverPalette>(48)
    private val composedCache = LruCache<String, Bitmap>(24)

    fun paletteOf(url: String): CoverPalette? = paletteCache.get(url)
    fun composedOf(url: String): Bitmap? = composedCache.get(url)

    fun putComposed(url: String, bmp: Bitmap) {
        composedCache.put(url, bmp)
    }

    /** 取色+浅底合成背景一次备好(后台线程调用):播放页打开首帧
     *  即完整,不再等取色门、滑动中途也不必现算 stackBlur */
    suspend fun precompute(url: String, w: Int, h: Int) {
        if (url.isEmpty() || !(url.startsWith("http") || (url.startsWith("data:") || url.startsWith("localcover:") || url.startsWith("asset:")))) return
        if (paletteCache.get(url) != null) return
        val full = load(url) ?: return
        val pal = try {
            sampleCoverPalette(full)
        } catch (_: Exception) {
            null
        } ?: return
        paletteCache.put(url, pal)
        if (pal.darkUi && w > 0 && h > 0) {
            val blur = loadBlurred(url) ?: return
            try {
                composedCache.put(url, composeLightBg(blur, pal, w, h))
            } catch (_: Exception) {
            }
        }
    }
}

/** 封面 Bitmap 助手(队列/播放页共用;tiny=低清版,blurred=强模糊版) */
@Composable
fun CoverBitmap(
    url: String,
    tiny: Boolean = false,
    blurred: Boolean = false,
    full: Boolean = false,
    tile: Boolean = false,
    card: Boolean = false,
    posterBlur: Boolean = false,
    posterAmb: Boolean = false,
    enabled: Boolean = true
): Bitmap? {
    val key = when {
        posterAmb -> "$url|pamb"
        posterBlur -> "$url|pblur"
        blurred -> "$url|blur"
        tiny -> "$url|tiny"
        full -> "$url|full"
        tile -> "$url|tile"
        card -> "$url|card"
        else -> url
    }
    var bmp by remember(key) {
        mutableStateOf(when { tile -> CoverCache.tileOf(url); card -> CoverCache.cardOf(url); posterAmb -> CoverCache.posterAmbOf(url); posterBlur -> CoverCache.posterBlurOf(url); else -> CoverCache.get(key) })
    }
    // enabled=false 时不触发下载（海报卡暂停/预览不用模糊图，六期懒加载）
    LaunchedEffect(key, enabled) {
        if (enabled && bmp == null && url.isNotEmpty()) {
            bmp = when {
                posterAmb -> CoverCache.loadPosterAmb(url)
                posterBlur -> CoverCache.loadPosterBlurred(url)
                blurred -> CoverCache.loadBlurred(url)
                tiny -> CoverCache.loadTiny(url)
                full -> CoverCache.loadFull(url)
                tile -> CoverCache.loadTile(url)
                card -> CoverCache.loadCard(url)
                else -> CoverCache.load(url)
            }
        }
    }
    return bmp
}

@Composable
private fun CoverImage(url: String) {
    var bmp by remember(url) { mutableStateOf(CoverCache.get(url)) }
    LaunchedEffect(url) { if (bmp == null) bmp = CoverCache.load(url) }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(), contentDescription = null,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFEEEEEE)))
    }
}

@Composable
private fun PlayingWave(accent: Color, playing: Boolean) {
    // 十期：开海报墙（下层不可见）期间不组合无限动画，静态高度；
    // 关墙 opaque 翻回即恢复跳动
    if (NativePosterStore.opaque) {
        Row(
            modifier = Modifier.padding(end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until 5) {
                Box(
                    Modifier
                        .padding(horizontal = 1.2.dp)
                        .width(3.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "qwave")
    Row(
        modifier = Modifier.padding(end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until 5) {
            val h by transition.animateFloat(
                initialValue = if (playing) 5f else 8f,
                targetValue = if (playing) 15f else 8f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 320 + i * 70, delayMillis = i * 60),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "qw$i"
            )
            Box(
                Modifier
                    .padding(horizontal = 1.2.dp)
                    .width(3.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
        }
    }
}

/** 3.84.16 自绘队列弹层(代 ModalBottomSheet):开/关/回位全走定长
 * 补间,与播放页同规格(cheng 定:两个面、打开关闭都滑、都一样)。
 * M3 sheet 的弹簧在本工程无法换规格,故自绘:遮罩淡入 + 面板平移,
 * 下滑关闭照网页 setupBottomSheetGesture:标题栏与列表同一手势,
 * 下拉过 10dp 判定、列表到顶才拖卡片、松手过 70dp 关,不看速度
 * (甩回顶部不关)。 */
@Composable
fun NativeQueueRoot(
    onPlay: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onLoadMore: () -> Unit,
    onHidden: () -> Unit
) {
    val store = NativeQueueStore
    if (!store.visible) return
    val dark = store.dark
    val accent = store.accent
    val surface = if (dark) Color(0xFF1C1C1E) else Color.White
    val nameColor = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val subColor = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
    val titleColor = if (dark) Color(0xADEBEBF5) else Color(0xB83C3C43)
    val curBg = accent.copy(alpha = if (dark) 0.18f else 0.10f)

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sheetHState = remember { mutableStateOf(0) }
    val screenPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val offsetY = remember { Animatable(10000f) }
    // 遮罩透明度(3.84.17 对齐网页版 .sheet-mask:满 0.45、.36s 同曲线淡入淡出)
    val maskAlpha = remember { Animatable(0f) }
    // 面板透明度(3.84.24 与播放页看齐:面板本身也边滑边淡,拖动时跟手)
    val panelAlpha = remember { Animatable(0f) }
    // 速度对齐(3.84.24):面板只有约 0.6 屏高,与播放页同 450ms 时像素
    // 速度只有六成(cheng 体感队列收回慢)。时长按面板高/屏高缩放,
    // 速度曲线与播放页逐点重合
    fun slideRatio(): Float {
        val h = sheetHState.value
        return if (h > 0 && screenPx > 0f) (h / screenPx).coerceIn(0.3f, 1f) else 1f
    }
    var closing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun rebound() {
        scope.launch {
            val h = sheetHState.value
            val frac = if (h > 0) (offsetY.value / h).coerceIn(0f, 1f) else 0f
            val ratio = slideRatio()
            val dur = (450 * ratio * frac).toInt().coerceIn(80, 450)
            val fadeDur = (360 * ratio * frac).toInt().coerceIn(60, 360)
            launch {
                maskAlpha.animateTo(
                    0.45f,
                    tween(
                        durationMillis = fadeDur,
                        easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
                    )
                )
            }
            launch {
                panelAlpha.animateTo(
                    1f,
                    tween(
                        durationMillis = fadeDur,
                        easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
                    )
                )
            }
            try {
                offsetY.animateTo(
                    0f, tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            } catch (_: Exception) {
            }
        }
    }

    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            val h = sheetHState.value
            val remaining = if (h > 0) ((h - offsetY.value) / h).coerceIn(0f, 1f) else 1f
            val ratio = slideRatio()
            val fadeDur = (360 * ratio * remaining).toInt().coerceIn(60, 360)
            launch {
                maskAlpha.animateTo(
                    0f, tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            }
            launch {
                panelAlpha.animateTo(
                    0f, tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
                )
            }
            try {
                val dur = (450 * ratio * remaining).toInt().coerceIn(80, 450)
                offsetY.animateTo(
                    if (h > 0) h.toFloat() else 10000f,
                    tween(durationMillis = dur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
                )
            } catch (_: Exception) {
            }
            store.visible = false
            onHidden()
        }
    }

    // 打开(3.84.17 修正):一次性等面板量到高度再滑入。3.84.16 用
    // LaunchedEffect(sheetH) 触发,高度在首帧布局里多变、效应被反复
    // 取消,动画死在半路(真机:点队列滑不出来)。改为等到量高出现
    // (300ms 没量到按屏高兜底),只跑一次;参数对齐网页版 .sheet:
    // 位移 .45s cubic-bezier(0.32,0.72,0,1),遮罩 .36s 同曲线
    LaunchedEffect(Unit) {
        val h = withTimeoutOrNull(300) {
            snapshotFlow { sheetHState.value }.first { it > 0 }
        }
        val ratio = slideRatio()
        val fadeDur = (360 * ratio).toInt().coerceIn(120, 360)
        launch {
            maskAlpha.animateTo(
                0.45f, tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
            )
        }
        launch {
            panelAlpha.animateTo(
                1f, tween(durationMillis = fadeDur, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
            )
        }
        offsetY.snapTo((h ?: screenPx.toInt()).toFloat())
        offsetY.animateTo(
            0f, tween(durationMillis = (450 * ratio).toInt().coerceIn(120, 450), easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f))
        )
    }
    // hideSignal 跨开关累加:以本次合成值为基线(同播放页 3.82.2 教训)
    val openSignal = remember { store.hideSignal }
    LaunchedEffect(store.hideSignal) { if (store.hideSignal > openSignal) dismiss() }

    // 列表到顶判定(照网页 atTop:离顶 8px 以内算到顶)
    fun listAtTop(): Boolean =
        listState.firstVisibleItemIndex == 0 &&
            listState.firstVisibleItemScrollOffset <= with(density) { 8.dp.roundToPx() }

    // 拖动跟手淡出(照网页):卡片透明度 max(0.28, 1-位移/卡高),遮罩不动
    fun snapDragAlpha(off: Float) {
        val h = sheetHState.value
        if (h > 0) {
            scope.launch {
                panelAlpha.snapTo(maxOf(0.28f, 1f - (off / h).coerceIn(0f, 1f)))
            }
        }
    }

    // 下滑关闭(照网页 setupBottomSheetGesture):下拉过 10dp 判定,列表
    // 到顶才进入拖卡片;没到顶本次触摸取消——列表照常滚,同一指滚到顶
    // 也不接管,要抬手再拉。只认手指拖,甩动余速不转给卡片(甩回顶部
    // 不关);松手位移过 70dp 关、没过回弹,不看速度
    var gestureMode by remember { mutableStateOf(0) } // 0未定 1拖卡片 2取消
    var gestureAccum by remember { mutableStateOf(0f) }
    var gesturePending by remember { mutableStateOf(0f) }
    var gestureOffset by remember { mutableStateOf(0f) }
    var gestureFlinging by remember { mutableStateOf(false) }
    val sheetNested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            if (gestureFlinging) {
                // 甩动中手指按住列表:算新一次触摸,重新判定
                gestureFlinging = false
                gestureMode = 0
                gestureAccum = 0f
                gesturePending = 0f
            }
            gestureAccum += available.y
            if (gestureMode == 0 && gestureAccum > with(density) { 10.dp.toPx() }) {
                gestureMode = if (listAtTop()) 1 else 2
                if (gestureMode == 1) {
                    scope.launch { offsetY.stop() }
                    gestureOffset = (offsetY.value + gesturePending)
                        .coerceIn(0f, if (sheetHState.value > 0) sheetHState.value.toFloat() else Float.MAX_VALUE)
                    gesturePending = 0f
                    scope.launch { offsetY.snapTo(gestureOffset) }
                    snapDragAlpha(gestureOffset)
                }
            }
            if (gestureMode == 1 && gestureOffset > 0f && available.y < 0f) {
                val consumed = maxOf(available.y, -gestureOffset)
                gestureOffset += consumed
                scope.launch { offsetY.snapTo(gestureOffset) }
                snapDragAlpha(gestureOffset)
                return Offset(0f, consumed)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.Drag) return Offset.Zero
            if (available.y > 0f) {
                when (gestureMode) {
                    1 -> {
                        gestureOffset = (gestureOffset + available.y)
                            .coerceIn(0f, if (sheetHState.value > 0) sheetHState.value.toFloat() else Float.MAX_VALUE)
                        scope.launch { offsetY.snapTo(gestureOffset) }
                        snapDragAlpha(gestureOffset)
                        return Offset(0f, available.y)
                    }
                    0 -> {
                        gesturePending += available.y
                        return Offset(0f, available.y)
                    }
                }
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            gestureFlinging = true
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            gestureFlinging = false
            if (gestureMode == 1) {
                if (gestureOffset > with(density) { 70.dp.toPx() }) dismiss() else rebound()
            }
            gestureMode = 0
            gestureAccum = 0f
            gesturePending = 0f
            return Velocity.Zero
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 遮罩:独立补间淡入淡出(参数见上),点击关闭
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = maskAlpha.value))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = sheetHState.value > 0
                ) { dismiss() }
        )
        val items = store.items
        // 预取封面:打开卡片就后台预下前 100 张(6 路并行),滑动时直接贴图,
        // 不边滑边下载解码(cheng 2026-12-12 定;约 2-4MB 流量)
        LaunchedEffect(items) {
            val urls = items.take(100).map { it.cover }
                .filter { it.isNotEmpty() && CoverCache.get(it) == null }
            urls.chunked(6).forEach { chunk ->
                coroutineScope {
                    chunk.map { url -> async { CoverCache.load(url) } }.awaitAll()
                }
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .offset { IntOffset(0, offsetY.value.roundToInt()) }
                .alpha(panelAlpha.value)
                .onSizeChanged { sheetHState.value = it.height }
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = 16.dp)
                .shadow(16.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(surface)
        ) {
            // 标题行：播放列表 · N 首（居中）＋编辑/完成（右）；整行可拖关
            Box(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var dragPos = 0f
                        var active = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                // 照网页:标题栏与列表同一手势,列表没到顶拖标题栏不动
                                active = true // 标题栏下拉无条件关，不受列表位置影响（cheng 定）
                                dragPos = offsetY.value
                                if (active) scope.launch { offsetY.stop() }
                            },
                            onVerticalDrag = { change, dy ->
                                if (!active) return@detectVerticalDragGestures
                                change.consume()
                                dragPos = (dragPos + dy)
                                    .coerceIn(0f, if (sheetHState.value > 0) sheetHState.value.toFloat() else Float.MAX_VALUE)
                                scope.launch { offsetY.snapTo(dragPos) }
                                snapDragAlpha(dragPos)
                            },
                            onDragEnd = {
                                if (!active) return@detectVerticalDragGestures
                                if (dragPos > with(density) { 70.dp.toPx() }) dismiss() else rebound()
                            },
                            onDragCancel = { if (active) rebound() }
                        )
                    }
                    .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)
            ) {
                Text(
                    text = if (items.firstOrNull()?.key?.startsWith("radio_") == true)
                        "电台列表 · ${items.size} 个台"
                    else "播放列表 · ${items.size} 首",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = titleColor, letterSpacing = 0.3.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
                if (items.isNotEmpty()) {
                    Text(
                        text = if (store.editMode) "完成" else "编辑",
                        fontSize = 13.sp, letterSpacing = (-0.13).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .offset(x = 8.dp)
                            // 浮层定位(照网页 absolute):报高 0,内边距不撑标题行,
                            // 标题上下缘才对得上网页;自身按实高居中放置
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, 0) {
                                    placeable.place(0, -placeable.height / 2)
                                }
                            }
                            .clickable { store.editMode = !store.editMode }
                            .padding(8.dp)
                    )
                }
            }
            if (items.isEmpty()) {
                Text(
                    text = "暂无歌曲", fontSize = 14.sp, letterSpacing = (-0.14).sp,
                    color = subColor,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp)
                )
            } else {
                // 列表高按整屏高 54%(照网页 54vh);screenHeightDp 扣状态栏,
                // 基数小一截,列表会短约 22dp、卡片总高对不上网页
                val listMaxH = with(density) {
                    LocalWindowInfo.current.containerSize.height.toDp() * 0.54f
                }
                var lastMoreAt by remember { mutableStateOf(0L) }
                LaunchedEffect(listState, items.size) {
                    snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                        .collectLatest { last ->
                            if (last >= items.size - 3) {
                                val now = System.currentTimeMillis()
                                if (now - lastMoreAt > 1500) { lastMoreAt = now; onLoadMore() }
                            }
                        }
                }
                // 打开时滚到当前曲
                LaunchedEffect(Unit) {
                    val ci = items.indexOfFirst { it.key == store.curKey }
                    if (ci > 2) listState.scrollToItem(ci - 1)
                }
                val stridePx = with(density) { 66.dp.toPx() }
                var dragIdx by remember { mutableStateOf<Int?>(null) }
                var dragFrom by remember { mutableStateOf(0) }
                var dragDy by remember { mutableStateOf(0f) }
                LazyColumn(
                    state = listState,
                    userScrollEnabled = dragIdx == null,
                    contentPadding = PaddingValues(top = 2.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = listMaxH)
                        .padding(horizontal = 10.dp)
                        .nestedScroll(sheetNested)
                ) {
                    itemsIndexed(items, key = { idx, it -> "$idx|${it.key}" }) { i, item ->
                        val on = item.key == store.curKey
                        val isDragged = dragIdx == i
                        // 拖动预览位置(与网页版 preview() 同算法):序号实时按落点重排
                        var dispPos = i
                        var shiftTarget = 0
                        if (dragIdx != null) {
                            val steps = (dragDy / stridePx).roundToInt()
                            val to = (dragFrom + steps).coerceIn(0, items.size - 1)
                            dispPos = when {
                                isDragged -> to
                                steps > 0 && i in (dragFrom + 1)..to -> i - 1
                                steps < 0 && i in to until dragFrom -> i + 1
                                else -> i
                            }
                            if (!isDragged) {
                                shiftTarget = when {
                                    steps > 0 && i in (dragFrom + 1)..to -> -stridePx.roundToInt()
                                    steps < 0 && i in to until dragFrom -> stridePx.roundToInt()
                                    else -> 0
                                }
                            }
                        }
                        // 让位动画只在编辑模式挂(拖动排序才用得上);平时每行
                        // 不建动画,快速滑动时新行进场少一道手续
                        val shiftAnim = if (store.editMode) {
                            val a by animateIntOffsetAsState(
                                targetValue = IntOffset(0, shiftTarget),
                                animationSpec = tween(180),
                                label = "qshift$i"
                            )
                            a
                        } else IntOffset.Zero
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDragged) 6f else 0f)
                                .offset {
                                    if (isDragged) IntOffset(0, dragDy.roundToInt()) else shiftAnim
                                }
                                .then(if (isDragged) Modifier.shadow(12.dp, RoundedCornerShape(12.dp)) else Modifier)
                                .clip(RoundedCornerShape(12.dp))
                                // 被拖行必须实底(网页版同款白卡):先铺 surface 实色,
                                // 当前曲再叠主题色淡染——3.80.0 只铺 10% 淡染,拖起来透出底下行、糊成一片
                                .background(if (isDragged) surface else Color.Transparent)
                                .background(if (on) curBg else Color.Transparent)
                                .clickable(enabled = !store.editMode) {
                                    if (item.key == store.curKey) dismiss() else onPlay(item.key)
                                }
                                .padding(10.dp)
                        ) {
                            CoverImage(item.cover)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "${dispPos + 1}. ${item.name}",
                                    fontSize = 15.sp, letterSpacing = (-0.15).sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (on) accent else nameColor,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                if (!item.key.startsWith("radio_")) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = item.artist,
                                    fontSize = 12.sp, letterSpacing = (-0.12).sp,
                                    color = subColor,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                }
                            }
                            if (on) PlayingWave(accent, store.playing)
                            if (store.editMode) {
                                Text(
                                    text = "移除",
                                    fontSize = 13.sp, letterSpacing = (-0.13).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent,
                                    modifier = Modifier
                                        .clickable { onRemove(item.key) }
                                        .padding(horizontal = 6.dp, vertical = 8.dp)
                                )
                                Text(
                                    text = "≡",
                                    fontSize = 19.sp, color = subColor,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 10.dp)
                                        .pointerInput(i) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    dragIdx = i; dragFrom = i; dragDy = 0f
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume(); dragDy += amount.y
                                                },
                                                onDragEnd = {
                                                    val steps = (dragDy / stridePx).roundToInt()
                                                    val to = (dragFrom + steps).coerceIn(0, items.size - 1)
                                                    if (to != dragFrom) onMove(item.key, to)
                                                    dragIdx = null; dragDy = 0f
                                                },
                                                onDragCancel = { dragIdx = null; dragDy = 0f }
                                            )
                                        }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
