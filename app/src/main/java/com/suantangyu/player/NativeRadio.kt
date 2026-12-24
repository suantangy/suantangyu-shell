package com.suantangyu.player

// 电台（cheng 2026-12-22 定版）：接云听官方目录（2026-12-23 定，只留云听），
// 国内台按热度排、可搜台名、可收藏。直播流走现有脑队列（luri 直播），
// 无进度、上下首换台。页签开关在设置「底部页签」卡。

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

private const val RADIO_HEART_PATH =
    "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"

data class RadioStation(
    val uuid: String,
    val name: String,
    val url: String,
    val favicon: String = "",
    val tags: String = "",
    val codec: String = "",
    val bitrate: Int = 0
) {
    fun toJson(): JSONObject = JSONObject()
        .put("uuid", uuid).put("name", name).put("url", url)
        .put("favicon", favicon).put("tags", tags)
        .put("codec", codec).put("bitrate", bitrate)

    companion object {
        fun of(o: JSONObject): RadioStation? {
            val url = o.optString("url_resolved").ifEmpty { o.optString("url") }
            val name = o.optString("name").trim()
            if (url.isEmpty() || name.isEmpty()) return null
            return RadioStation(
                o.optString("stationuuid").ifEmpty { o.optString("uuid") },
                name, url, o.optString("favicon"), o.optString("tags"),
                o.optString("codec"), o.optInt("bitrate")
            )
        }
    }
}

object NativeRadioStore {
    var slotShown by mutableStateOf(false)
    var tabOn by mutableStateOf(NativeStorage.get("aq_radio_tab") != "0")
    var stations by mutableStateOf<List<RadioStation>>(emptyList())
    var loading by mutableStateOf(false)
    var err by mutableStateOf("")
    var query by mutableStateOf("")
    var cat by mutableStateOf("全部") // 全部/音乐/新闻/收藏
    var favs by mutableStateOf<List<RadioStation>>(loadFavs())
    var recent by mutableStateOf<List<RadioStation>>(loadList("aq_radio_recent"))
    var current by mutableStateOf<RadioStation?>(null)
    var loadedOnce = false
    fun logoFor(s: RadioStation): String = s.favicon

    private fun loadFavs(): List<RadioStation> = loadList("aq_radio_favs")

    private fun loadList(key: String): List<RadioStation> = try {
        val a = JSONArray(NativeStorage.get(key)?.ifEmpty { "[]" } ?: "[]")
        (0 until a.length()).mapNotNull { RadioStation.of(a.optJSONObject(it) ?: JSONObject()) }
    } catch (_: Exception) { emptyList() }

    fun isFav(s: RadioStation): Boolean = favs.any { it.uuid == s.uuid && it.uuid.isNotEmpty() || it.url == s.url }

    fun notePlayed(s: RadioStation) {
        current = s
        recent = (listOf(s) + recent.filterNot { it.url == s.url }).take(50)
        val a = JSONArray(); for (f in recent) a.put(f.toJson())
        NativeStorage.set("aq_radio_recent", a.toString())
        NativeStorage.set("aq_radio_current", s.toJson().toString())
    }

    /** 按正在播的键认台（换台后收藏/最近认准新台，cheng 2026-12-22） */
    fun stationForKey(songKey: String, name: String, cover: String): RadioStation? {
        if (!songKey.startsWith("radio_")) return null
        val uuid = songKey.removePrefix("radio_").substringBefore("|")
        val all = favs + recent + stations
        all.firstOrNull { it.uuid == uuid }?.let { return it }
        val sj = try {
            KeepAliveService.instance?.songJsonForKey(songKey)
        } catch (_: Exception) { null }
        val url = sj?.optString("luri").orEmpty()
        if (url.isEmpty()) return currentStation()
        return RadioStation(uuid, name, url, cover, "", "", 0)
    }

    fun currentStation(): RadioStation? {
        current?.let { return it }
        return try {
            val t = NativeStorage.get("aq_radio_current") ?: return null
            RadioStation.of(JSONObject(t))?.also { current = it }
        } catch (_: Exception) { null }
    }

    private fun saveList(key: String, list: List<RadioStation>) {
        val a = JSONArray(); for (f in list) a.put(f.toJson())
        NativeStorage.set(key, a.toString())
    }

    /** 旧收藏/最近迁云听：按台名对上换云听台（节目名刷新），对不上删（cheng 2026-12-23 定） */
    fun migrateToYt(catalog: List<RadioStation>) {
        fun norm(n: String) = n.lowercase()
            .replace(Regex("\\([^)]*\\)"), "").replace(Regex("（[^）]*）"), "")
            .replace(Regex("fm\\s*[0-9.]+"), "").replace(Regex("[\\s·・—_-]+"), "")
        val byName = catalog.associateBy { norm(it.name) }
        fun mapOne(s: RadioStation): RadioStation? {
            if (s.uuid.startsWith("yt")) {
                return catalog.firstOrNull { it.uuid == s.uuid }
                    ?: byName[norm(s.name)]
            }
            byName[norm(s.name)]?.let { return it }
            val n = norm(s.name)
            val generic = setOf("音乐之声", "新闻广播", "交通广播", "经济之声",
                "中国之声", "综合广播", "音乐广播")
            return catalog.firstOrNull {
                val k = norm(it.name)
                k.length > 3 && k !in generic && n.contains(k)
            }
        }
        favs = favs.mapNotNull { mapOne(it) }.distinctBy { it.uuid }
        recent = recent.mapNotNull { mapOne(it) }.distinctBy { it.uuid }
        current?.let { current = mapOne(it) }
        saveList("aq_radio_favs", favs)
        saveList("aq_radio_recent", recent)
        current?.let { NativeStorage.set("aq_radio_current", it.toJson().toString()) }
    }

    fun toggleFav(s: RadioStation) {
        favs = if (isFav(s)) favs.filterNot { it.url == s.url } else favs + s
        val a = JSONArray(); for (f in favs) a.put(f.toJson())
        NativeStorage.set("aq_radio_favs", a.toString())
    }
}

object NativeRadioEngine {
    private val io = Executors.newSingleThreadExecutor()

    // 云听目录缓存（分类 -> 台表），进程内有效
    private val ytCache = HashMap<String, List<RadioStation>>()
    @Volatile private var ytComplete = false

    private fun ytGet(path: String, query: String): JSONArray? {
        return try {
            val ts = System.currentTimeMillis().toString()
            val text = (if (query.isNotEmpty()) query + "&" else "") +
                "timestamp=" + ts + "&key=f0fc4c668392f9f9a447e48584c214ee"
            val sign = java.security.MessageDigest.getInstance("MD5")
                .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
                .uppercase()
            val c = URL("https://ytmsout.radio.cn" + path)
                .openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 12000
            c.setRequestProperty("timestamp", ts)
            c.setRequestProperty("sign", sign)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("equipmentId", "0000")
            c.setRequestProperty("platformCode", "WEB")
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (c.responseCode != 200) return null
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                .optJSONArray("data")
        } catch (_: Exception) { null }
    }

    /** 云听全目录：32 省并发拉、按 contentId 去重（cheng 2026-12-23 定云听主力） */
    private fun ytCatalog(catId: String): List<RadioStation> {
        ytCache[catId]?.let { return it }
        val provinces = ytGet("/web/appProvince/list/all", "") ?: return emptyList()
        val codes = (0 until provinces.length()).mapNotNull {
            provinces.optJSONObject(it)?.optInt("provinceCode", -1)?.takeIf { x -> x >= 0 }
        }
        val out = java.util.Collections.synchronizedList(
            ArrayList<Triple<Int, Int, RadioStation>>()
        )
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(8)
        val latch = java.util.concurrent.CountDownLatch(codes.size)
        for ((pi, code) in codes.withIndex()) {
            pool.execute {
                try {
                    val q = "categoryId=" + catId + "&provinceCode=" + code
                    val a = ytGet("/web/appBroadcast/list?" + q, q)
                    if (a == null) failed.incrementAndGet()
                    if (a != null) {
                        for (i in 0 until a.length()) {
                            val o = a.optJSONObject(i) ?: continue
                            val name = o.optString("title").trim()
                            val url = o.optString("mp3PlayUrlHigh")
                                .ifEmpty { o.optString("playUrlMulti") }
                                .ifEmpty { o.optString("playUrlLow") }
                            if (name.isEmpty() || url.isEmpty()) continue
                            out.add(Triple(pi, i,
                                RadioStation(
                                    "yt" + o.optString("contentId"), name, url,
                                    o.optString("image"),
                                    o.optString("subtitle")
                                        .removePrefix("正在直播："), "m3u8", 0
                                )
                            ))
                        }
                    }
                } finally { latch.countDown() }
            }
        }
        latch.await(60, java.util.concurrent.TimeUnit.SECONDS)
        pool.shutdown()
        // 按省份顺序＋云听原顺序固定排（cheng 2026-12-23 修）
        val list = out.sortedWith(compareBy({ it.first }, { it.second }))
            .map { it.third }.distinctBy { it.uuid }
        // 有省拉失败不缓存，下次重试补齐
        if (list.isNotEmpty() && failed.get() == 0) ytCache[catId] = list
        if (catId == "0") ytComplete = failed.get() == 0 && list.isNotEmpty()
        return list
    }

    private var loadGen = 0

    fun load() {
        val st = NativeRadioStore
        val gen = ++loadGen
        st.loading = true; st.err = ""
        io.execute {
            val q = st.query.trim()
            var list: List<RadioStation> = emptyList()
            var failed = false
            if (q.isNotEmpty()) {
                list = ytCatalog("0").filter { it.name.contains(q) }
                if (list.isEmpty()) failed = ytCatalog("0").isEmpty()
            } else {
                val catId = when (st.cat) {
                    "热门" -> "7"; "综合" -> "2120776302536601600"
                    "新闻" -> "9"; "财经" -> "11"; "生活" -> "13"
                    "交通" -> "15"; "综艺" -> "17"; "音乐" -> "5"
                    "故事" -> "19"; "民族" -> "21"
                    else -> "0"
                }
                list = ytCatalog(catId)
                if (list.isEmpty()) failed = true
            }
            // 目录到手先迁旧收藏/最近（只迁一次也无妨，幂等）
            // 目录没拉全不迁移，防误删收藏（cheng 2026-12-23 定）
            if (q.isEmpty() && st.cat == "全部" && list.isNotEmpty() && ytComplete) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    NativeRadioStore.migrateToYt(list)
                }
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (gen != loadGen) return@post
                st.loading = false
                if (failed && list.isEmpty()) st.err = "电台连不上，稍后再试"
                else { st.stations = list; st.loadedOnce = true }
            }
        }
    }

    private fun songJson(s: RadioStation): JSONObject = JSONObject()
        .put("songmid", "radio_" + s.uuid.ifEmpty { s.url.hashCode().toString() })
        .put("name", s.name)
        .put("artist", "电台")
        .put("album", "电台")
        .put("cover", NativeRadioStore.logoFor(s))
        .put("luri", s.url)
        .put("source", "radio")

    fun play(s: RadioStation, queue: List<RadioStation>) {
        // 最近由服务真出声时记（cheng 2026-12-22 定），这里只记当前台
        NativeRadioStore.current = s
        try {
            val act = MainActivity.instance ?: return
            // 队列最多 100 个台，从点的台往后取（cheng 2026-12-22 定）
            val idx = queue.indexOfFirst { it.url == s.url }.coerceAtLeast(0)
            val capped = queue.drop(idx).take(100)
            val arr = JSONArray(); for (x in capped) arr.put(songJson(x))
            val snap = JSONObject().put("v", 3).put("mode", "list")
                .put("curKey", AqData.keyOf(songJson(s))).put("queue", arr)
            act.startService(
                Intent(act, KeepAliveService::class.java)
                    .setAction(KeepAliveService.ACTION_QUEUE_SNAPSHOT)
                    .putExtra("json", snap.toString())
            )
            act.startService(
                Intent(act, KeepAliveService::class.java)
                    .setAction(KeepAliveService.ACTION_BRAIN_CMD)
                    .putExtra("cmd", "playkey")
                    .putExtra("key", AqData.keyOf(songJson(s)))
            )
        } catch (_: Exception) {
            try {
                Toast.makeText(MainActivity.instance, "播放失败", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
        }
    }
}

private class RadioPal(dark: Boolean) {
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF3F3F6)
    val card = if (dark) Color(0xFF1C1C1E) else Color(0xFFFAFAFC)
    val fill = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEEF)
    val label = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val label2 = if (dark) Color(0x99EBEBF5) else Color(0xB83C3C43)
    val label3 = if (dark) Color(0x73EBEBF5) else Color(0x8C3C3C43)
}

@Composable
fun NativeRadioRoot() {
    val st = NativeRadioStore
    val dark = NativeDockStore.dark
    val pal = remember(dark) { RadioPal(dark) }
    val accent = NativeDockStore.accent

    LaunchedEffect(st.slotShown) {
        if (st.slotShown && !st.loadedOnce) NativeRadioEngine.load()
    }

    Box(Modifier.fillMaxSize().background(pal.bg)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val topInset = if (NativeHomeStore.rectTopPx > 0) {
            with(density) { NativeHomeStore.rectTopPx.toDp() }
        } else 51.dp
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(topInset))
            val list = when {
                st.query.isNotEmpty() -> st.stations
                st.cat == "收藏" -> st.favs
                st.cat == "最近" -> st.recent
                else -> st.stations
            }
            // 搜索框+分类随列表滚动，只留标题顶栏（cheng 2026-12-22 定）
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    bottom = 150.dp
                )
            ) {
            item {
            // 搜索框
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp)).background(pal.fill)
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                if (st.query.isEmpty()) {
                    Text("搜电台名", color = pal.label3, fontSize = 15.sp)
                }
                BasicTextField(
                    value = st.query,
                    onValueChange = { st.query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = pal.label, fontSize = 15.sp),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onSearch = { NativeRadioEngine.load() }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(12.dp))
            // 分类
            Row(
                Modifier.padding(horizontal = 16.dp)
                    .horizontalScroll(rememberScrollState())
            ) {
                for (c in listOf("全部", "最近", "收藏", "热门", "综合", "新闻", "财经", "生活", "交通", "综艺", "音乐", "故事", "民族")) {
                    val on = st.cat == c && st.query.isEmpty()
                    Box(
                        Modifier.clip(RoundedCornerShape(16.dp))
                            .background(if (on) accent else pal.fill)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                st.cat = c; st.query = ""
                                if (c != "收藏" && c != "最近") NativeRadioEngine.load()
                            }
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(
                            c, fontSize = 14.sp,
                            color = if (on) Color.White else pal.label2,
                            fontWeight = if (on) FontWeight(600) else FontWeight.Normal
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            }
            when {
                st.loading && list.isEmpty() -> item { Box(
                    Modifier.fillMaxWidth().padding(top = 60.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(color = accent) } }
                st.err.isNotEmpty() && list.isEmpty() -> item { Text(
                    st.err, color = pal.label2, fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 40.dp)
                ) }
                list.isEmpty() -> item { Text(
                    when (st.cat) {
                        "收藏" -> "还没有收藏的电台，点台右侧的心收藏"
                        "最近" -> "还没有听过的电台"
                        else -> "没找到电台"
                    },
                    color = pal.label2, fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 40.dp)
                ) }
                else -> items(list, key = { it.url }) { s ->
                        val playing = NativeDockStore.trackKey ==
                            AqData.keyOf(
                                JSONObject()
                                    .put("songmid", "radio_" + s.uuid.ifEmpty { s.url.hashCode().toString() })
                                    .put("name", s.name)
                            )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                .clip(RoundedCornerShape(14.dp)).background(pal.card)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { NativeRadioEngine.play(s, list) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val logo = st.logoFor(s)
                            val bmp = if (logo.isNotEmpty()) CoverBitmap(logo, tile = true) else null
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
                                    .background(pal.fill),
                                contentAlignment = Alignment.Center
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bmp.asImageBitmap(), null,
                                        Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Text("📻", fontSize = 20.sp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.name, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (playing) accent else pal.label,
                                    fontSize = 16.sp,
                                    fontWeight = if (playing) FontWeight(600) else FontWeight.Normal
                                )
                                val sub = listOf(
                                    s.tags.split(",").firstOrNull()?.trim().orEmpty(),
                                    if (s.bitrate > 0) s.bitrate.toString() + "k" else s.codec
                                ).filter { it.isNotEmpty() }.joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    Text(
                                        sub, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = pal.label3, fontSize = 12.sp
                                    )
                                }
                            }
                            val fav = st.isFav(s)
                            // 红心向主页看齐＋动效（cheng 2026-12-22 定）
                            Box(
                                Modifier.size(34.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        val was = st.isFav(s)
                                        st.toggleFav(s)
                                        if (!was) {
                                            try { NativeLikeFxStore.play() } catch (_: Exception) {
                                            }
                                        } else {
                                            NativeLikeFxStore.kind = ""
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                val heartPath = remember {
                                    androidx.compose.ui.graphics.vector.PathParser()
                                        .parsePathString(RADIO_HEART_PATH).toPath()
                                }
                                Canvas(Modifier.size(20.dp).likeFxAnchor()) {
                                    val scale = size.minDimension / 24f
                                    val path = androidx.compose.ui.graphics.Path().apply {
                                        addPath(heartPath)
                                        transform(
                                            androidx.compose.ui.graphics.Matrix().apply {
                                                scale(scale, scale, 1f)
                                            }
                                        )
                                    }
                                    if (fav) {
                                        drawPath(path, color = Color(0xFFFA2D48))
                                    } else {
                                        drawPath(
                                            path, color = pal.label3,
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                width = 2.15f * scale
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}
