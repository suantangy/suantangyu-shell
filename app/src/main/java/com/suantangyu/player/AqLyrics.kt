package com.suantangyu.player

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * 3.101.0：歌词数据层（数据本地化第四批）——逐函数移植网页 1_225 的
 * 歌词系统：五站歌词接口、YRC/QRC/KRC 逐字转增强 LRC、QRC 的 3DES-EDE
 * 解密（网页是手写 DES，壳用 javax.crypto DESede，二者等价、已交叉
 * 验证）、KRC 的 XOR＋zlib 解密、parseLrc＋attachKtvWords 扫字轴、
 * pickBestLyricMatch、loadLyrics 取词管线与跨站重匹配（rematch）候选池。
 * 时间单位：内部一律秒（Double），与网页一致；出门转 ms 在引擎层。
 */
object AqLyrics {

    class Word(var t: Double, var end: Double?, var text: String, var realDur: Boolean = false) {
        var dur: Double = 0.0
        var w: Double? = null
    }

    class Line(var t: Double, var text: String, var words: MutableList<Word>? = null) {
        var ktv: Boolean = false
        var ktvStart: Double = 0.0
        var ktvEnd: Double = 0.0
        var worded: Boolean = false
    }

    class Res(var lyric: String = "", var trans: String = "", var roma: String = "", var worded: Boolean = false) {
        var qrcHex: String = ""
        var needQrcDecrypt: Boolean = false
        var wordRaw: String = ""
    }

    // ---------------- 基础工具 ----------------

    fun b64Decode(s: String): String {
        return try {
            val bytes = java.util.Base64.getMimeDecoder().decode(s)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    /** 网页 atob_safe：解不出返回空串 */
    fun atobSafe(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        return try {
            b64Decode(s.replace(Regex("""\s+"""), ""))
        } catch (_: Exception) {
            ""
        }
    }

    fun inflateZlibBytes(data: ByteArray): String {
        if (data.isEmpty()) return ""
        fun inflateAll(inf: Inflater, input: ByteArray): ByteArray {
            inf.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            inf.end()
            return out.toByteArray()
        }
        try {
            val t = String(inflateAll(Inflater(false), data), Charsets.UTF_8)
            if (t.contains("[")) return t
        } catch (_: Exception) {
        }
        try {
            if (data.size > 6 && data[0] == 0x78.toByte()) {
                val raw = data.copyOfRange(2, data.size - 4)
                val t2 = String(inflateAll(Inflater(true), raw), Charsets.UTF_8)
                if (t2.contains("[")) return t2
            }
        } catch (_: Exception) {
        }
        return ""
    }

    // ---------------- LRC 解析 ----------------

    fun parseLrcTimeToken(mm: String, ss: String, frac: String?): Double {
        val f = frac?.toIntOrNull() ?: 0
        val div = if (frac != null && frac.length == 3) 1000 else 100
        return (mm.toIntOrNull() ?: 0) * 60.0 + (ss.toIntOrNull() ?: 0) + f.toDouble() / div
    }

    private val reHead = Regex("""\[(\d{1,2}):(\d{1,2})(?:\.(\d{1,3}))?]""")
    private val reHeadStrip = Regex("""\[\d{1,2}:\d{1,2}(?:\.\d{1,3})?]""")
    private val reWord = Regex("""<(\d{1,2}):(\d{1,2})(?:\.(\d{1,3}))?(?:,(\d+(?:\.\d+)?))?>([^<]*)|<(\d+(?:\.\d+)?)(?:,(\d+(?:\.\d+)?))?>([^<]*)""")

    fun parseLrc(lrc: String?): MutableList<Line> {
        val lines = ArrayList<Line>()
        if (lrc.isNullOrEmpty()) return lines
        for (rawLine in lrc.split(Regex("""\r?\n"""))) {
            val times = ArrayList<Double>()
            for (m in reHead.findAll(rawLine)) {
                times.add(parseLrcTimeToken(m.groupValues[1], m.groupValues[2], m.groups[3]?.value))
            }
            if (times.isEmpty()) continue
            val payload = rawLine.replace(reHeadStrip, "").trim()
            if (payload.isEmpty()) continue
            val words = ArrayList<Word>()
            var plain = ""
            var hasWord = false
            for (wm in reWord.findAll(payload)) {
                hasWord = true
                val g = wm.groupValues
                if (wm.groups[1] != null) {
                    val wt = parseLrcTimeToken(g[1], g[2], wm.groups[3]?.value)
                    val wdur = if (wm.groups[4] != null) g[4].toDoubleOrNull() ?: 0.0 else 0.0
                    val wtxt = g[5]
                    plain += wtxt
                    if (wtxt.isNotEmpty()) {
                        val item = Word(wt, null, wtxt)
                        if (wdur > 0.02) {
                            item.end = wt + wdur
                            item.dur = wdur
                            item.realDur = true
                        }
                        words.add(item)
                    }
                } else if (wm.groups[6] != null) {
                    val wt2 = g[6].toDoubleOrNull() ?: 0.0
                    val wdur2 = if (wm.groups[7] != null) g[7].toDoubleOrNull() ?: 0.0 else 0.0
                    val wtxt2 = g[8]
                    plain += wtxt2
                    if (wtxt2.isNotEmpty()) {
                        val item = Word(wt2, null, wtxt2)
                        if (wdur2 > 0.02) {
                            item.end = wt2 + wdur2
                            item.dur = wdur2
                            item.realDur = true
                        }
                        words.add(item)
                    }
                }
            }
            if (!hasWord) {
                plain = payload.replace(Regex("""<[^>]+>"""), "").trim()
            } else if (plain.isEmpty()) {
                plain = payload.replace(Regex("""<[^>]+>"""), "").trim()
            }
            if (plain.isEmpty()) continue
            for (t0 in times) {
                val item = Line(t0, plain)
                if (words.isNotEmpty()) item.words = ArrayList(words)
                lines.add(item)
            }
        }
        lines.sortBy { it.t }
        attachKtvWords(lines)
        return lines
    }

    // ---------------- 逐字轴 ----------------

    fun ktvCharWeight(ch: String): Double {
        if (ch.isEmpty()) return 0.12
        val c = ch[0]
        if (c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf') return 1.0
        if ("，。！？、；：…—·".contains(c)) return 0.18
        if (c.isWhitespace()) return 0.12
        if (c.isLetterOrDigit() && c.code < 128) return 0.42
        return 0.32
    }

    class Unit2(val text: String, val w: Double)

    private fun codePoints(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            out.add(String(Character.toChars(cp)))
            i += Character.charCount(cp)
        }
        return out
    }

    fun splitUnits(plain: String?): List<Unit2> {
        val chars = codePoints(plain ?: "")
        val units = ArrayList<Unit2>()
        var buf = ""
        fun flush() {
            if (buf.isEmpty()) return
            units.add(Unit2(buf, maxOf(0.5, buf.length * 0.42)))
            buf = ""
        }
        for (ch in chars) {
            val c = ch[0]
            if ((c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9')) {
                buf += ch
                continue
            }
            flush()
            units.add(Unit2(ch, ktvCharWeight(ch)))
        }
        flush()
        return units.filter { it.text.replace(Regex("""\s+"""), "").isNotEmpty() }
    }

    fun attachKtvWords(lines: MutableList<Line>): MutableList<Line> {
        if (lines.isEmpty()) return lines
        for (i in lines.indices) {
            val L = lines[i]
            val start0 = L.t
            val nextT = if (i + 1 < lines.size) lines[i + 1].t else start0 + maxOf(2.8, codePoints(L.text).size * 0.32)
            val gap = maxOf(0.35, nextT - start0)
            val txtLen = maxOf(1, codePoints(L.text).size)
            val estSing = minOf(gap * 0.88, maxOf(0.75, 0.38 * txtLen + 0.15))
            val ws = L.words
            if (ws != null && ws.isNotEmpty()) {
                var hasReal = 0
                var minT = Double.POSITIVE_INFINITY
                var maxT = Double.NEGATIVE_INFINITY
                for (w in ws) {
                    hasReal++
                    if (w.t < minT) minT = w.t
                    if (w.t > maxT) maxT = w.t
                }
                val wordedOk = hasReal >= maxOf(1, (ws.size * 0.6).toInt()) && maxT.isFinite() && minT.isFinite()
                var endLimit: Double
                if (wordedOk) {
                    val gapAfter = maxOf(0.0, nextT - maxT)
                    val hold = minOf(0.9, maxOf(0.12, gapAfter * 0.35))
                    endLimit = minOf(nextT - 0.02, maxT + hold)
                } else {
                    endLimit = minOf(nextT - 0.06, start0 + estSing)
                    for (w in ws) {
                        if (w.t < start0) w.t = start0
                        if (w.t > endLimit) w.t = endLimit
                    }
                }
                var maxRealEnd = maxT
                for (wj in ws.indices) {
                    val nT = if (wj + 1 < ws.size) ws[wj + 1].t else endLimit
                    val cur = ws[wj]
                    val wt0 = cur.t
                    val curEnd = cur.end
                    if (cur.realDur && curEnd != null && curEnd > wt0 + 0.02) {
                        val hardCap = maxOf(nT + 0.05, endLimit)
                        cur.end = minOf(curEnd, hardCap)
                        cur.dur = maxOf(0.04, cur.end!! - wt0)
                    } else if (curEnd != null && curEnd > wt0 + 0.02) {
                        cur.end = minOf(curEnd, maxOf(nT, endLimit))
                        cur.dur = maxOf(0.04, cur.end!! - wt0)
                    } else {
                        cur.end = maxOf(wt0 + 0.04, minOf(nT, endLimit))
                        cur.dur = maxOf(0.04, cur.end!! - wt0)
                    }
                    if (cur.end!! > maxRealEnd) maxRealEnd = cur.end!!
                    if (cur.w == null) cur.w = ktvCharWeight(cur.text)
                }
                L.ktv = true
                L.ktvStart = if (wordedOk) minT else start0
                L.ktvEnd = maxOf(endLimit, maxRealEnd)
                L.worded = wordedOk
                continue
            }
            val units = splitUnits(L.text)
            if (units.isEmpty()) {
                L.words = ArrayList()
                L.ktv = false
                continue
            }
            val singStart = start0
            var singEnd = minOf(nextT - 0.06, start0 + estSing)
            if (singEnd - singStart < 0.36) {
                singEnd = minOf(nextT - 0.05, start0 + maxOf(0.5, gap * 0.88))
            }
            val singSpan = maxOf(0.28, singEnd - singStart)
            var totalW = 0.0
            for (u in units) totalW += u.w
            if (totalW < 0.01) totalW = units.size.toDouble()
            val words = ArrayList<Word>()
            var acc = 0.0
            for (u in units) {
                val w0 = u.w / totalW
                val t0 = singStart + acc * singSpan
                acc += w0
                val t1 = singStart + acc * singSpan
                val word = Word(t0, maxOf(t0 + 0.05, t1), u.text)
                word.w = u.w
                words.add(word)
            }
            L.words = words
            L.ktv = true
            L.ktvStart = singStart
            L.ktvEnd = singEnd
            L.worded = false
        }
        return lines
    }

    // ---------------- 增强 LRC 格式化 ----------------

    fun fmtLrcTag(secIn: Double): String {
        var sec = secIn
        if (!(sec >= 0)) sec = 0.0
        val mm = Math.floor(sec / 60).toInt()
        val ss = sec - mm * 60
        val ms = Math.round(ss * 1000)
        val sInt = (ms / 1000).toInt()
        val sFrac = (ms % 1000).toInt()
        fun p2(v: Int) = if (v < 10) "0$v" else "$v"
        fun p3(v: Int) = if (v < 10) "00$v" else if (v < 100) "0$v" else "$v"
        return "[" + p2(mm) + ":" + p2(sInt) + "." + p3(sFrac) + "]"
    }

    fun fmtLrcWord(secIn: Double, text: String?, durOrEnd: Double?): String {
        var sec = secIn
        if (!(sec >= 0)) sec = 0.0
        val mm = Math.floor(sec / 60).toInt()
        val ss = sec - mm * 60
        val ms = Math.round(ss * 1000)
        val sInt = (ms / 1000).toInt()
        val sFrac = (ms % 1000).toInt()
        fun p2(v: Int) = if (v < 10) "0$v" else "$v"
        fun p3(v: Int) = if (v < 10) "00$v" else if (v < 100) "0$v" else "$v"
        var head = "<" + p2(mm) + ":" + p2(sInt) + "." + p3(sFrac)
        if (durOrEnd != null && durOrEnd.isFinite() && durOrEnd > 0.02) {
            var d = durOrEnd
            if (d > sec + 0.05 && d - sec <= 8 && sec >= 0.5) {
                if (d - sec < d * 0.85) d = d - sec
            }
            if (d > 0.02) head += "," + String.format(java.util.Locale.US, "%.3f", d)
        }
        return head + ">" + (text ?: "")
    }

    private class RawWord(val ms: Double, val dur: Double, val text: String)

    fun yrcToEnhancedLrc(yrc: String?): String {
        if (yrc.isNullOrEmpty()) return ""
        val out = ArrayList<String>()
        for (rawLine in yrc.split(Regex("""\r?\n"""))) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val hm = Regex("""^\[(\d+)\s*,\s*(\d+)](.*)$""").find(line) ?: continue
            val lineStart = (hm.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000
            val rest = hm.groupValues[3]
            val words = ArrayList<RawWord>()
            for (wm in Regex("""\(\s*(\d+)\s*,\s*(\d+)\s*,?\s*\d*\s*\)([^(]*)""").findAll(rest)) {
                val wt = (wm.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000
                val dur = (wm.groupValues[2].toDoubleOrNull() ?: 0.0) / 1000
                val txt = wm.groupValues[3]
                if (txt.isNotEmpty()) words.add(RawWord(wt * 1000, if (dur > 0.02) dur else 0.0, txt))
            }
            if (words.isEmpty()) {
                val plain = rest.replace(Regex("""\([^)]*\)"""), "").trim()
                if (plain.isNotEmpty()) out.add(fmtLrcTag(lineStart) + plain)
                continue
            }
            val sb = StringBuilder(fmtLrcTag(lineStart))
            for (w in words) sb.append(fmtLrcWord(w.ms / 1000, w.text, w.dur))
            out.add(sb.toString())
        }
        return out.joinToString("\n")
    }

    fun qrcToEnhancedLrc(qrc: String?): String {
        if (qrc.isNullOrEmpty()) return ""
        var s = qrc
        val xml = Regex("""LyricContent=["']([\s\S]*?)["']""").find(s)
        if (xml != null) s = xml.groupValues[1]
        s = s.replace("\\n", "\n")
        val out = ArrayList<String>()
        for (rawLine in s.split(Regex("""\r?\n"""))) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val hm = Regex("""^\[(\d+)\s*,\s*(\d+)](.*)$""").find(line) ?: continue
            val lineStartMs = hm.groupValues[1].toDoubleOrNull() ?: 0.0
            val lineStart = lineStartMs / 1000
            val rest = hm.groupValues[3]
            val restTrim = rest.replace(Regex("""^\s+"""), "")
            if (restTrim.isEmpty()) continue
            var textBefore = Regex("""^[^(\[]+\(\s*\d+\s*,""").containsMatchIn(restTrim)
            var timeBefore = Regex("""^\(\s*\d+\s*,""").containsMatchIn(restTrim)
            if (!textBefore && !timeBefore) {
                if (Regex("""[^(\[]+\(\s*\d+\s*,""").containsMatchIn(restTrim)) textBefore = true
                else if (Regex("""\(\s*\d+\s*,\s*\d+""").containsMatchIn(restTrim)) timeBefore = true
            }
            fun pushWords(rawList: List<RawWord>): Boolean {
                if (rawList.isEmpty()) return false
                val firstMs = rawList[0].ms
                val absMode = firstMs.isFinite() && firstMs >= lineStartMs - 80
                val sb = StringBuilder(fmtLrcTag(lineStart))
                for (w in rawList) {
                    val tSec = if (absMode) w.ms / 1000 else lineStart + w.ms / 1000
                    sb.append(fmtLrcWord(tSec, w.text, w.dur))
                }
                out.add(sb.toString())
                return true
            }
            var done = false
            if (textBefore) {
                val preList = ArrayList<RawWord>()
                for (rm in Regex("""([^(\[]*?)\((\d+)\s*,\s*(\d+)\s*(?:,\s*\d+)?\)""").findAll(rest)) {
                    val pre = rm.groupValues[1]
                    if (pre.isEmpty()) continue
                    preList.add(RawWord(rm.groupValues[2].toDoubleOrNull() ?: 0.0, (rm.groupValues[3].toDoubleOrNull() ?: 0.0) / 1000, pre))
                }
                done = pushWords(preList)
            }
            if (!done && (timeBefore || !textBefore)) {
                val postList = ArrayList<RawWord>()
                for (pm in Regex("""\(\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*\d+)?\s*\)([^(]*)""").findAll(rest)) {
                    val post = pm.groupValues[3]
                    if (post.isEmpty()) continue
                    postList.add(RawWord(pm.groupValues[1].toDoubleOrNull() ?: 0.0, (pm.groupValues[2].toDoubleOrNull() ?: 0.0) / 1000, post))
                }
                done = pushWords(postList)
            }
            if (!done && !textBefore) {
                val preList2 = ArrayList<RawWord>()
                for (rm in Regex("""([^(\[]*?)\((\d+)\s*,\s*(\d+)\s*(?:,\s*\d+)?\)""").findAll(rest)) {
                    val pre = rm.groupValues[1]
                    if (pre.isEmpty()) continue
                    preList2.add(RawWord(rm.groupValues[2].toDoubleOrNull() ?: 0.0, (rm.groupValues[3].toDoubleOrNull() ?: 0.0) / 1000, pre))
                }
                done = pushWords(preList2)
            }
            if (!done) {
                val plain = rest.replace(Regex("""\([^)]*\)"""), "").trim()
                if (plain.isNotEmpty()) out.add(fmtLrcTag(lineStart) + plain)
            }
        }
        return out.joinToString("\n")
    }

    fun looksLikeWordTimedLyric(s: String?): Boolean {
        if (s.isNullOrEmpty()) return false
        return (Regex("""\[\d{2,},\d{2,}]""").containsMatchIn(s) && Regex("""\(\d+\s*,\s*\d+""").containsMatchIn(s)) ||
            Regex("""<\d{1,2}:\d{1,2}(?:\.\d+)?>""").containsMatchIn(s)
    }

    fun krcToEnhancedLrc(krc: String?): String {
        if (krc.isNullOrEmpty()) return ""
        var s = krc
        if (!s.contains("[") && s.length > 40) {
            val dec = decryptKugouKrc(s)
            if (dec.isNotEmpty() && dec.contains("[")) s = dec
        }
        val out = ArrayList<String>()
        for (rawLine in s.split(Regex("""\r?\n"""))) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val hm = Regex("""^\[(\d+)\s*,\s*(\d+)](.*)$""").find(line)
            if (hm == null) {
                if (Regex("""^\[\d{1,2}:\d{1,2}""").containsMatchIn(line)) out.add(line)
                continue
            }
            val lineStart = (hm.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000
            val rest = hm.groupValues[3]
            val words = ArrayList<RawWord>()
            for (wm in Regex("""<\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*\d+)?\s*>([^<]*)""").findAll(rest)) {
                val rel = (wm.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000
                val dur = (wm.groupValues[2].toDoubleOrNull() ?: 0.0) / 1000
                val txt = wm.groupValues[3]
                if (txt.isNotEmpty()) words.add(RawWord((lineStart + rel) * 1000, if (dur > 0.02) dur else 0.0, txt))
            }
            if (words.isEmpty()) {
                for (wm in Regex("""\(\s*(\d+)\s*,\s*(\d+)\s*\)([^()]*)""").findAll(rest)) {
                    val rel = (wm.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000
                    val dur = (wm.groupValues[2].toDoubleOrNull() ?: 0.0) / 1000
                    val txt = wm.groupValues[3]
                    if (txt.isNotEmpty()) words.add(RawWord((lineStart + rel) * 1000, if (dur > 0.02) dur else 0.0, txt))
                }
            }
            if (words.isEmpty()) {
                val plain = rest.replace(Regex("""<[^>]+>"""), "").replace(Regex("""\([^)]*\)"""), "").trim()
                if (plain.isNotEmpty()) out.add(fmtLrcTag(lineStart) + plain)
                continue
            }
            val sb = StringBuilder(fmtLrcTag(lineStart))
            for (w in words) sb.append(fmtLrcWord(w.ms / 1000, w.text, w.dur))
            out.add(sb.toString())
        }
        return out.joinToString("\n")
    }

    // ---------------- KRC 解密 ----------------

    private val krcKey = byteArrayOf(0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69)

    private fun krcXorBytes(encrypted: Any?): ByteArray? {
        val raw: ByteArray = when (encrypted) {
            is String -> try {
                java.util.Base64.getMimeDecoder().decode(encrypted.replace(Regex("""\s"""), ""))
            } catch (_: Exception) {
                return null
            }
            is ByteArray -> encrypted
            else -> return null
        }
        var start = 0
        if (raw.size > 4 && raw[0] == 0x6b.toByte() && raw[1] == 0x72.toByte() && raw[2] == 0x63.toByte() && raw[3] == 0x31.toByte()) start = 4
        val out = ByteArray(raw.size - start)
        for (j in out.indices) out[j] = (raw[start + j].toInt() xor krcKey[j % 16].toInt()).toByte()
        return out
    }

    fun decryptKugouKrc(encrypted: Any?): String {
        if (encrypted == null) return ""
        val out = krcXorBytes(encrypted) ?: return ""
        return try {
            val txt = String(out, Charsets.UTF_8)
            if (txt.contains("[") && (txt.contains("<") || txt.contains("("))) txt else ""
        } catch (_: Exception) {
            ""
        }
    }

    fun decryptKugouKrcAsync(encrypted: Any?): String {
        if (encrypted == null) return ""
        if (encrypted is String && encrypted.contains("[") && encrypted.contains("<")) return encrypted
        val out = krcXorBytes(encrypted) ?: return ""
        try {
            val direct = String(out, Charsets.UTF_8)
            if (direct.contains("[") && (direct.contains("<") || Regex("""\[\d+,\d+]""").containsMatchIn(direct))) return direct
        } catch (_: Exception) {
        }
        val inflated = inflateZlibBytes(out)
        if (inflated.isNotEmpty()) return inflated
        return ""
    }


    // ---------------- QRC 3DES（网页手写 DES 的逐位移植） ----------------
    // 注意：网页那套 DES 的位序与标准 DES 不同（bitNum 按 4 字节组内
    // 逆序取位），与 javax.crypto DESede 不兼容——QQ 的 QRC 密文正是
    // 这一变体，必须逐位照搬，不可用标准库替代（已用 JS 原版加密的
    // 密文交叉验证）。

    private val sbox1 = intArrayOf(14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13)
    private val sbox2 = intArrayOf(15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,15,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9)
    private val sbox3 = intArrayOf(10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12)
    private val sbox4 = intArrayOf(7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,10,13,8,9,4,5,11,12,7,2,14)
    private val sbox5 = intArrayOf(2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3)
    private val sbox6 = intArrayOf(12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13)
    private val sbox7 = intArrayOf(4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12)
    private val sbox8 = intArrayOf(13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11)
    private val keyRndShift = intArrayOf(1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1)
    private val keyPermC = intArrayOf(56,48,40,32,24,16,8,0,57,49,41,33,25,17,9,1,58,50,42,34,26,18,10,2,59,51,43,35)
    private val keyPermD = intArrayOf(62,54,46,38,30,22,14,6,61,53,45,37,29,21,13,5,60,52,44,36,28,20,12,4,27,19,11,3)
    private val keyCompression = intArrayOf(13,16,10,23,0,4,2,27,14,5,20,9,22,18,11,3,25,7,15,6,26,19,12,1,40,51,30,36,46,54,29,39,50,44,32,47,43,48,38,55,33,52,45,41,49,35,28,31)

    private fun desBitNum(bytes: ByteArray, b: Int, c: Int): Int {
        val byteIdx = (b / 32) * 4 + 3 - ((b % 32) / 8)
        val v = bytes[byteIdx].toInt() and 0xff
        return (((v shr (7 - (b % 8))) and 1) shl c)
    }

    private fun desBitNumIntR(a: Int, b: Int, c: Int): Int {
        return ((((a ushr (31 - b)) and 1) shl c) and 0xff)
    }

    private fun desBitNumIntL(a: Int, b: Int, c: Int): Int {
        return (((a shl b) and Int.MIN_VALUE) ushr c)
    }

    private fun desSboxBit(a: Int): Int {
        return ((a and 0x20) or ((a and 0x1f) ushr 1) or ((a and 1) shl 4))
    }

    private fun desKeySchedule(key: ByteArray, schedule: Array<IntArray>, mode: Int) {
        var c = 0
        var d = 0
        for (i in 0 until 28) {
            val j = 31 - i
            c = c or desBitNum(key, keyPermC[i], j)
            d = d or desBitNum(key, keyPermD[i], j)
        }
        for (i in 0 until 16) {
            c = (((c shl keyRndShift[i]) or (c ushr (28 - keyRndShift[i]))) and -16)
            d = (((d shl keyRndShift[i]) or (d ushr (28 - keyRndShift[i]))) and -16)
            val toGen = if (mode == 0) 15 - i else i
            schedule[toGen].fill(0)
            for (j in 0 until 24) {
                schedule[toGen][j / 8] = schedule[toGen][j / 8] or desBitNumIntR(c, keyCompression[j], 7 - (j % 8))
            }
            for (j in 24 until 48) {
                schedule[toGen][j / 8] = schedule[toGen][j / 8] or desBitNumIntR(d, keyCompression[j] - 27, 7 - (j % 8))
            }
        }
    }

    private fun desTripleKeySetup(key: ByteArray, schedule: Array<Array<IntArray>>, mode: Int) {
        if (mode == 1) {
            desKeySchedule(key.copyOfRange(0, 8), schedule[0], 1)
            desKeySchedule(key.copyOfRange(8, 16), schedule[1], 0)
            desKeySchedule(key.copyOfRange(16, 24), schedule[2], 1)
        } else {
            desKeySchedule(key.copyOfRange(0, 8), schedule[2], 0)
            desKeySchedule(key.copyOfRange(8, 16), schedule[1], 1)
            desKeySchedule(key.copyOfRange(16, 24), schedule[0], 0)
        }
    }

    private fun desIp(state: IntArray, input: ByteArray) {
        state[0] = (desBitNum(input,57,31) or desBitNum(input,49,30) or desBitNum(input,41,29) or desBitNum(input,33,28) or desBitNum(input,25,27) or desBitNum(input,17,26) or desBitNum(input,9,25) or desBitNum(input,1,24) or desBitNum(input,59,23) or desBitNum(input,51,22) or desBitNum(input,43,21) or desBitNum(input,35,20) or desBitNum(input,27,19) or desBitNum(input,19,18) or desBitNum(input,11,17) or desBitNum(input,3,16) or desBitNum(input,61,15) or desBitNum(input,53,14) or desBitNum(input,45,13) or desBitNum(input,37,12) or desBitNum(input,29,11) or desBitNum(input,21,10) or desBitNum(input,13,9) or desBitNum(input,5,8) or desBitNum(input,63,7) or desBitNum(input,55,6) or desBitNum(input,47,5) or desBitNum(input,39,4) or desBitNum(input,31,3) or desBitNum(input,23,2) or desBitNum(input,15,1) or desBitNum(input,7,0))
        state[1] = (desBitNum(input,56,31) or desBitNum(input,48,30) or desBitNum(input,40,29) or desBitNum(input,32,28) or desBitNum(input,24,27) or desBitNum(input,16,26) or desBitNum(input,8,25) or desBitNum(input,0,24) or desBitNum(input,58,23) or desBitNum(input,50,22) or desBitNum(input,42,21) or desBitNum(input,34,20) or desBitNum(input,26,19) or desBitNum(input,18,18) or desBitNum(input,10,17) or desBitNum(input,2,16) or desBitNum(input,60,15) or desBitNum(input,52,14) or desBitNum(input,44,13) or desBitNum(input,36,12) or desBitNum(input,28,11) or desBitNum(input,20,10) or desBitNum(input,12,9) or desBitNum(input,4,8) or desBitNum(input,62,7) or desBitNum(input,54,6) or desBitNum(input,46,5) or desBitNum(input,38,4) or desBitNum(input,30,3) or desBitNum(input,22,2) or desBitNum(input,14,1) or desBitNum(input,6,0))
    }

    private fun desInvIp(state: IntArray, output: ByteArray) {
        output[3] = (desBitNumIntR(state[1],7,7) or desBitNumIntR(state[0],7,6) or desBitNumIntR(state[1],15,5) or desBitNumIntR(state[0],15,4) or desBitNumIntR(state[1],23,3) or desBitNumIntR(state[0],23,2) or desBitNumIntR(state[1],31,1) or desBitNumIntR(state[0],31,0)).toByte()
        output[2] = (desBitNumIntR(state[1],6,7) or desBitNumIntR(state[0],6,6) or desBitNumIntR(state[1],14,5) or desBitNumIntR(state[0],14,4) or desBitNumIntR(state[1],22,3) or desBitNumIntR(state[0],22,2) or desBitNumIntR(state[1],30,1) or desBitNumIntR(state[0],30,0)).toByte()
        output[1] = (desBitNumIntR(state[1],5,7) or desBitNumIntR(state[0],5,6) or desBitNumIntR(state[1],13,5) or desBitNumIntR(state[0],13,4) or desBitNumIntR(state[1],21,3) or desBitNumIntR(state[0],21,2) or desBitNumIntR(state[1],29,1) or desBitNumIntR(state[0],29,0)).toByte()
        output[0] = (desBitNumIntR(state[1],4,7) or desBitNumIntR(state[0],4,6) or desBitNumIntR(state[1],12,5) or desBitNumIntR(state[0],12,4) or desBitNumIntR(state[1],20,3) or desBitNumIntR(state[0],20,2) or desBitNumIntR(state[1],28,1) or desBitNumIntR(state[0],28,0)).toByte()
        output[7] = (desBitNumIntR(state[1],3,7) or desBitNumIntR(state[0],3,6) or desBitNumIntR(state[1],11,5) or desBitNumIntR(state[0],11,4) or desBitNumIntR(state[1],19,3) or desBitNumIntR(state[0],19,2) or desBitNumIntR(state[1],27,1) or desBitNumIntR(state[0],27,0)).toByte()
        output[6] = (desBitNumIntR(state[1],2,7) or desBitNumIntR(state[0],2,6) or desBitNumIntR(state[1],10,5) or desBitNumIntR(state[0],10,4) or desBitNumIntR(state[1],18,3) or desBitNumIntR(state[0],18,2) or desBitNumIntR(state[1],26,1) or desBitNumIntR(state[0],26,0)).toByte()
        output[5] = (desBitNumIntR(state[1],1,7) or desBitNumIntR(state[0],1,6) or desBitNumIntR(state[1],9,5) or desBitNumIntR(state[0],9,4) or desBitNumIntR(state[1],17,3) or desBitNumIntR(state[0],17,2) or desBitNumIntR(state[1],25,1) or desBitNumIntR(state[0],25,0)).toByte()
        output[4] = (desBitNumIntR(state[1],0,7) or desBitNumIntR(state[0],0,6) or desBitNumIntR(state[1],8,5) or desBitNumIntR(state[0],8,4) or desBitNumIntR(state[1],16,3) or desBitNumIntR(state[0],16,2) or desBitNumIntR(state[1],24,1) or desBitNumIntR(state[0],24,0)).toByte()
    }

    private fun desF(stateIn: Int, key: IntArray): Int {
        val t1 = (desBitNumIntL(stateIn,31,0) or ((stateIn and 0xf0000000.toInt()) ushr 1) or desBitNumIntL(stateIn,4,5) or desBitNumIntL(stateIn,3,6) or ((stateIn and 0x0f000000) ushr 3) or desBitNumIntL(stateIn,8,11) or desBitNumIntL(stateIn,7,12) or ((stateIn and 0x00f00000) ushr 5) or desBitNumIntL(stateIn,12,17) or desBitNumIntL(stateIn,11,18) or ((stateIn and 0x000f0000) ushr 7) or desBitNumIntL(stateIn,16,23))
        val t2 = (desBitNumIntL(stateIn,15,0) or ((stateIn and 0x0000f000) shl 15) or desBitNumIntL(stateIn,20,5) or desBitNumIntL(stateIn,19,6) or ((stateIn and 0x00000f00) shl 13) or desBitNumIntL(stateIn,24,11) or desBitNumIntL(stateIn,23,12) or ((stateIn and 0x000000f0) shl 11) or desBitNumIntL(stateIn,28,17) or desBitNumIntL(stateIn,27,18) or ((stateIn and 0x0000000f) shl 9) or desBitNumIntL(stateIn,0,23))
        val x0 = ((t1 ushr 24) and 0xff) xor key[0]
        val x1 = ((t1 ushr 16) and 0xff) xor key[1]
        val x2 = ((t1 ushr 8) and 0xff) xor key[2]
        val x3 = ((t2 ushr 24) and 0xff) xor key[3]
        val x4 = ((t2 ushr 16) and 0xff) xor key[4]
        val x5 = ((t2 ushr 8) and 0xff) xor key[5]
        var state = ((sbox1[desSboxBit(x0 ushr 2)] shl 28) or (sbox2[desSboxBit(((x0 and 3) shl 4) or (x1 ushr 4))] shl 24) or (sbox3[desSboxBit(((x1 and 15) shl 2) or (x2 ushr 6))] shl 20) or (sbox4[desSboxBit(x2 and 63)] shl 16) or (sbox5[desSboxBit(x3 ushr 2)] shl 12) or (sbox6[desSboxBit(((x3 and 3) shl 4) or (x4 ushr 4))] shl 8) or (sbox7[desSboxBit(((x4 and 15) shl 2) or (x5 ushr 6))] shl 4) or sbox8[desSboxBit(x5 and 63)])
        state = (desBitNumIntL(state,15,0) or desBitNumIntL(state,6,1) or desBitNumIntL(state,19,2) or desBitNumIntL(state,20,3) or desBitNumIntL(state,28,4) or desBitNumIntL(state,11,5) or desBitNumIntL(state,27,6) or desBitNumIntL(state,16,7) or desBitNumIntL(state,0,8) or desBitNumIntL(state,14,9) or desBitNumIntL(state,22,10) or desBitNumIntL(state,25,11) or desBitNumIntL(state,4,12) or desBitNumIntL(state,17,13) or desBitNumIntL(state,30,14) or desBitNumIntL(state,9,15) or desBitNumIntL(state,1,16) or desBitNumIntL(state,7,17) or desBitNumIntL(state,23,18) or desBitNumIntL(state,13,19) or desBitNumIntL(state,31,20) or desBitNumIntL(state,26,21) or desBitNumIntL(state,2,22) or desBitNumIntL(state,8,23) or desBitNumIntL(state,18,24) or desBitNumIntL(state,12,25) or desBitNumIntL(state,29,26) or desBitNumIntL(state,5,27) or desBitNumIntL(state,21,28) or desBitNumIntL(state,10,29) or desBitNumIntL(state,3,30) or desBitNumIntL(state,24,31))
        return state
    }

    private fun desCrypt(input: ByteArray, output: ByteArray, key: Array<IntArray>) {
        val block = input.copyOf()
        val state = intArrayOf(0, 0)
        desIp(state, block)
        for (idx in 0 until 15) {
            val t = state[1]
            state[1] = desF(state[1], key[idx]) xor state[0]
            state[0] = t
        }
        state[0] = desF(state[1], key[15]) xor state[0]
        desInvIp(state, output)
    }

    private fun desTripleCrypt(input: ByteArray, output: ByteArray, key: Array<Array<IntArray>>) {
        desCrypt(input, output, key[0])
        desCrypt(output, output, key[1])
        desCrypt(output, output, key[2])
    }

    // ---------------- QRC 解密（3DES-EDE） ----------------

    private const val QRC_KEY = "!@#)(*\$%123ZXC!@!@#)(NHL"

    fun tripleDesDecryptQrc(encryptedBytes: ByteArray): ByteArray? {
        if (encryptedBytes.isEmpty()) return null
        return try {
            val keyBytes = ByteArray(24)
            for (i in 0 until 24) keyBytes[i] = QRC_KEY[i].code.toByte()
            val schedule = Array(3) { Array(16) { IntArray(6) } }
            desTripleKeySetup(keyBytes, schedule, 0)
            val decrypted = ByteArray(encryptedBytes.size)
            val inputBlock = ByteArray(8)
            val outputBlock = ByteArray(8)
            var offset = 0
            while (offset < encryptedBytes.size) {
                inputBlock.fill(0)
                val n = minOf(8, encryptedBytes.size - offset)
                System.arraycopy(encryptedBytes, offset, inputBlock, 0, n)
                desTripleCrypt(inputBlock, outputBlock, schedule)
                System.arraycopy(outputBlock, 0, decrypted, offset, n)
                offset += 8
            }
            decrypted
        } catch (_: Exception) {
            null
        }
    }

    fun hexToBytesQrc(hex: String?): ByteArray? {
        val s = (hex ?: "").replace(Regex("""\s+"""), "")
        if (s.isEmpty() || s.length % 2 != 0) return null
        if (!Regex("""^[0-9a-fA-F]+$""").matches(s)) return null
        val out = ByteArray(s.length / 2)
        for (i in out.indices) out[i] = s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }

    fun decryptQqQrc(hexOrStr: String?): String {
        return try {
            if (hexOrStr.isNullOrEmpty()) return ""
            val s = hexOrStr
            if (s.contains("LyricContent") || (s.contains("[") && s.contains("("))) return s
            val bytes = hexToBytesQrc(s) ?: return ""
            val dec = tripleDesDecryptQrc(bytes) ?: return ""
            val plain = inflateZlibBytes(dec)
            if (plain.isNotEmpty() && (plain.contains("[") || plain.contains("LyricContent"))) return plain
            try {
                val t = String(dec, Charsets.UTF_8)
                if (t.contains("[")) return t
            } catch (_: Exception) {
            }
            plain
        } catch (_: Exception) {
            ""
        }
    }

    // ---------------- 载荷归一 ----------------

    fun normalizeLyricPayload(res: Res?): Res {
        if (res == null) return Res()
        var lyric = res.lyric
        val trans = res.trans
        val roma = res.roma
        val wr = res.wordRaw.trim()
        var worded = false
        if (wr.length > 8) {
            try {
                var enh = ""
                if (Regex("""\[\d+,\d+]""").containsMatchIn(wr) && Regex("""\(\d+,\d+""").containsMatchIn(wr)) {
                    enh = yrcToEnhancedLrc(wr)
                } else if (Regex("""\[\d+:\d+""").containsMatchIn(wr) && wr.contains("),")) {
                    enh = qrcToEnhancedLrc(wr)
                } else if (looksLikeWordTimedLyric(wr)) {
                    enh = yrcToEnhancedLrc(wr).ifEmpty { qrcToEnhancedLrc(wr) }.ifEmpty { wr }
                } else {
                    enh = yrcToEnhancedLrc(wr).ifEmpty { qrcToEnhancedLrc(wr) }.ifEmpty { krcToEnhancedLrc(wr) }
                }
                if (enh.isNotEmpty() && (enh.contains("<") || looksLikeWordTimedLyric(enh))) {
                    lyric = enh
                    worded = true
                }
            } catch (_: Exception) {
            }
        }
        if (!worded && lyric.isNotEmpty() && looksLikeWordTimedLyric(lyric)) {
            try {
                val e2 = yrcToEnhancedLrc(lyric).ifEmpty { qrcToEnhancedLrc(lyric) }
                if (e2.isNotEmpty() && e2.contains("<")) {
                    lyric = e2
                    worded = true
                }
            } catch (_: Exception) {
            }
        }
        if (!worded) worded = lyric.contains("<")
        val out = Res(lyric, trans, roma, worded)
        out.needQrcDecrypt = res.needQrcDecrypt
        out.qrcHex = res.qrcHex
        return out
    }

    fun isWordedLyricRes(res: Res?): Boolean {
        if (res == null || res.lyric.isEmpty()) return false
        if (res.worded) return true
        val s = res.lyric
        if (Regex("""<\d{1,2}:\d{1,2}(?:\.\d+)?(?:,\d+(?:\.\d+)?)?>""").containsMatchIn(s)) return true
        if (Regex("""<\d+(?:\.\d+)?(?:,\d+(?:\.\d+)?)?>""").containsMatchIn(s) && s.contains("[")) return true
        return false
    }

    // ---------------- 歌词接口（五站） ----------------

    private fun jsonpExtractObj(text: String?): JSONObject? {
        if (text.isNullOrEmpty()) return null
        AqData.parseBody(text)?.let { return it }
        val i = text.indexOf('{')
        val j = text.lastIndexOf('}')
        if (i >= 0 && j > i) {
            try {
                return JSONObject(text.substring(i, j + 1))
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun lyricNetease(id: String?): Res {
        if (id.isNullOrEmpty()) return Res()
        try {
            val urls = listOf(
                "https://music.163.com/api/song/lyric?id=" + AqData.enc(id) + "&lv=-1&kv=-1&tv=-1&yv=1&ytv=1&yrv=1",
                "https://music.163.com/api/song/lyric?id=" + AqData.enc(id) + "&lv=-1&kv=-1&tv=-1"
            )
            var d: JSONObject? = null
            for (u in urls) {
                if (d != null && d.optJSONObject("lrc") != null) break
                val got = AqData.neJson(u, 6)
                if (got != null && got.optJSONObject("lrc") != null) d = got
            }
            var lyric = d?.optJSONObject("lrc")?.optString("lyric", "") ?: ""
            val trans = d?.optJSONObject("tlyric")?.optString("lyric", "") ?: ""
            val roma = d?.optJSONObject("romalrc")?.optString("lyric", "") ?: ""
            val yrc = d?.optJSONObject("yrc")?.optString("lyric", "") ?: ""
            if (yrc.length > 8) {
                try {
                    val enhanced = yrcToEnhancedLrc(yrc)
                    if (enhanced.isNotEmpty() && Regex("""\[\d{1,3}:\d{2}""").containsMatchIn(enhanced) && enhanced.contains("<")) {
                        lyric = enhanced
                    }
                } catch (_: Exception) {
                }
            }
            if (lyric.replace(Regex("""\s+"""), "").length < 4) return Res()
            if (!Regex("""\[[0-9]{1,3}:[0-9]{2}""").containsMatchIn(lyric) && !lyric.contains("<")) return Res()
            val r = Res(lyric, trans, roma, lyric.contains("<"))
            r.wordRaw = yrc
            return r
        } catch (_: Exception) {
            return Res()
        }
    }

    fun lyricKuwo(idIn: String?): Res {
        if (idIn.isNullOrEmpty()) return Res()
        val id = idIn.replace(Regex("""^MUSIC_"""), "")
        try {
            val urls = listOf(
                "https://www.kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=" + AqData.enc(id),
                "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + AqData.enc(id),
                "http://www.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + AqData.enc(id)
            )
            val hdr = mapOf("Referer" to "https://www.kuwo.cn/", "Accept" to "application/json")
            for (u in urls) {
                val d = AqData.parseBody(AqData.getText(u, hdr, 6)) ?: continue
                val data = d.optJSONObject("data") ?: d
                var lyric = ""
                val lrclist = data.optJSONArray("lrclist")
                if (lrclist != null) {
                    val sb = StringBuilder()
                    for (i in 0 until lrclist.length()) {
                        val line = lrclist.optJSONObject(i) ?: continue
                        val t = line.optString("time", "").toDoubleOrNull() ?: line.optDouble("t", 0.0)
                        val m = Math.floor(t / 60).toInt()
                        val sRaw = t % 60
                        val sStr = String.format(java.util.Locale.US, "%.2f", sRaw)
                        val mm = if (m < 10) "0$m" else "$m"
                        val ss = if ((sStr.toDoubleOrNull() ?: 0.0) < 10) "0$sStr" else sStr
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append("[").append(mm).append(":").append(ss).append("]")
                            .append(line.optString("lineLyric", "").ifEmpty { line.optString("text", "") })
                    }
                    lyric = sb.toString()
                } else {
                    lyric = data.optString("lyric", "").ifEmpty {
                        data.optString("lrc", "").ifEmpty { data.optJSONObject("songinfo")?.optString("lyric", "") ?: "" }
                    }
                }
                if (lyric.replace(Regex("""\s+"""), "").length >= 4) {
                    return Res(lyric, "")
                }
            }
            return Res()
        } catch (_: Exception) {
            return Res()
        }
    }

    fun lyricKugou(song: JSONObject?): Res {
        try {
            if (song == null) return Res()
            val hash = song.optString("hash", "").ifEmpty { song.optString("kugouHash", "").ifEmpty { song.optString("songmid", "") } }
            val name = song.optString("name", "")
            val artist = song.optString("artist", "")
            if (hash.isEmpty() && name.isEmpty()) return Res()
            val keyword = (if (artist.isNotEmpty()) "$artist - " else "") + name
            val searchUrl = "http://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=" +
                AqData.enc(keyword.ifEmpty { hash }) +
                "&duration=" + AqData.enc(song.optString("interval", "")) +
                "&hash=" + AqData.enc(hash)
            val hdr = mapOf("Referer" to "https://www.kugou.com/")
            val d = AqData.parseBody(AqData.getText(searchUrl, hdr, 6)) ?: return Res()
            val candidates = AqData.jList(d.optJSONArray("candidates"))
            if (candidates.isEmpty()) return Res()
            var c0 = candidates[0]
            try {
                val wantN = name.lowercase()
                val wantA = artist.lowercase().split(Regex("""[/、,&]"""))[0]
                var bestC: JSONObject? = null
                var bestS = -1
                for (c in candidates) {
                    val cn = c.optString("song", "").ifEmpty { c.optString("songname", "").ifEmpty { c.optString("keyword", "") } }.lowercase()
                    val ca = c.optString("singer", "").ifEmpty { c.optString("artist", "") }.lowercase()
                    var sc = 0
                    if (wantN.isNotEmpty() && cn.isNotEmpty() && (cn == wantN || cn.contains(wantN) || wantN.contains(cn))) sc += 6
                    if (wantA.isNotEmpty() && ca.isNotEmpty() && (ca.contains(wantA) || wantA.contains(ca))) sc += 4
                    if (sc > bestS) {
                        bestS = sc
                        bestC = c
                    }
                }
                if (bestC != null && bestS >= 6) c0 = bestC
            } catch (_: Exception) {
            }
            val cid = c0.optString("id", "")
            val akey = c0.optString("accesskey", "")
            // 优先 KRC 逐字
            try {
                val dlKrc = "http://lyrics.kugou.com/download?ver=1&client=pc&id=" + AqData.enc(cid) +
                    "&accesskey=" + AqData.enc(akey) + "&fmt=krc&charset=utf8"
                val dK = AqData.parseBody(AqData.getText(dlKrc, hdr, 6))
                val contentKrc = dK?.optString("content", "") ?: ""
                if (contentKrc.isNotEmpty()) {
                    var krcPlain = ""
                    try {
                        krcPlain = if (contentKrc.contains("[") && contentKrc.contains("<")) {
                            contentKrc
                        } else {
                            decryptKugouKrcAsync(contentKrc).ifEmpty { decryptKugouKrc(contentKrc) }
                        }
                    } catch (_: Exception) {
                        krcPlain = ""
                    }
                    if (krcPlain.isNotEmpty()) {
                        val enhK = krcToEnhancedLrc(krcPlain)
                        if (enhK.isNotEmpty() && enhK.contains("<")) {
                            val r = Res(enhK, "", "", true)
                            r.wordRaw = krcPlain
                            return r
                        }
                    }
                }
            } catch (_: Exception) {
            }
            val dl = "http://lyrics.kugou.com/download?ver=1&client=pc&id=" + AqData.enc(cid) +
                "&accesskey=" + AqData.enc(akey) + "&fmt=lrc&charset=utf8"
            val d2 = AqData.parseBody(AqData.getText(dl, hdr, 6))
            val contentLrc = d2?.optString("content", "") ?: ""
            if (contentLrc.isEmpty()) return Res()
            var lyric = contentLrc
            try {
                if (!lyric.contains("[")) lyric = atobSafe(lyric).ifEmpty { contentLrc }
            } catch (_: Exception) {
            }
            if (lyric.replace(Regex("""\s+"""), "").length < 4) return Res()
            return Res(lyric, "")
        } catch (_: Exception) {
            return Res()
        }
    }

    private fun isValidLrcText(lyric: String?): Boolean {
        if (lyric.isNullOrEmpty() || lyric.replace(Regex("""\s+"""), "").length < 4) return false
        return Regex("""\[[0-9]{1,3}:[0-9]{2}(?:\.[0-9]+)?]""").containsMatchIn(lyric) ||
            (Regex("""\[\d+,\d+]""").containsMatchIn(lyric) && Regex("""\(\d+\s*,\s*\d+""").containsMatchIn(lyric))
    }

    private fun normalizeQQLyricPayload(data: JSONObject?): Res? {
        if (data == null) return null
        var lyric = data.optString("lyric", "")
        var qrcRaw: Any? = data.opt("qrc") ?: data.opt("qrcLyric")
        var qrcStr = if (qrcRaw is String) qrcRaw else ""
        var trans = data.optString("trans", "").ifEmpty { data.optString("transLyric", "") }
        if (lyric.isNotEmpty() && !lyric.contains("[") && !lyric.contains("<")) {
            if (!Regex("""^[0-9A-Fa-f]{64,}$""").matches(lyric.replace(Regex("""\s"""), ""))) {
                try {
                    lyric = atobSafe(lyric).ifEmpty { lyric }
                } catch (_: Exception) {
                }
            }
        }
        if (qrcStr.isNotEmpty() && !qrcStr.contains("[")) {
            try {
                qrcStr = atobSafe(qrcStr).ifEmpty { qrcStr }
            } catch (_: Exception) {
            }
        }
        if (trans.isNotEmpty() && !trans.contains("[")) {
            try {
                trans = atobSafe(trans).ifEmpty { trans }
            } catch (_: Exception) {
            }
        }
        var wordedLyric = ""
        val candidates = ArrayList<String>()
        if (qrcStr.isNotEmpty()) candidates.add(qrcStr)
        if (lyric.isNotEmpty()) candidates.add(lyric)
        for (c in candidates) {
            if (looksLikeWordTimedLyric(c) || (c.contains("(") && Regex("""\[\d+,\d+]""").containsMatchIn(c))) {
                try {
                    val converted = qrcToEnhancedLrc(c)
                    if (converted.isNotEmpty() && isValidLrcText(converted) && converted.contains("<")) {
                        wordedLyric = converted
                        break
                    }
                    val yTry = yrcToEnhancedLrc(c)
                    if (yTry.isNotEmpty() && isValidLrcText(yTry) && yTry.contains("<")) {
                        wordedLyric = yTry
                        break
                    }
                } catch (_: Exception) {
                }
            }
        }
        if (wordedLyric.isNotEmpty()) {
            val r = Res(wordedLyric, trans, "", true)
            return r
        }
        var hexCand = ""
        if (lyric.isNotEmpty() && Regex("""^[0-9A-Fa-f]{64,}$""").matches(lyric.replace(Regex("""\s"""), ""))) {
            hexCand = lyric.replace(Regex("""\s"""), "")
        } else if (qrcStr.isNotEmpty() && Regex("""^[0-9A-Fa-f]{64,}$""").matches(qrcStr.replace(Regex("""\s"""), ""))) {
            hexCand = qrcStr.replace(Regex("""\s"""), "")
        }
        if (hexCand.isNotEmpty()) {
            val r = Res("", trans, "", false)
            r.needQrcDecrypt = true
            r.qrcHex = hexCand
            return r
        }
        if (!isValidLrcText(lyric)) return null
        return Res(lyric, trans, "", lyric.contains("<"))
    }

    private fun normalizeQQLyricPayloadAsync(data: JSONObject?): Res? {
        val base = normalizeQQLyricPayload(data) ?: return null
        if (!base.needQrcDecrypt || base.qrcHex.isEmpty()) return base
        try {
            val plain = decryptQqQrc(base.qrcHex)
            if (plain.isEmpty()) return if (base.lyric.isNotEmpty()) base else null
            var converted = ""
            try {
                converted = qrcToEnhancedLrc(plain)
            } catch (_: Exception) {
            }
            if (converted.isEmpty() || !converted.contains("<")) {
                try {
                    converted = yrcToEnhancedLrc(plain)
                } catch (_: Exception) {
                }
            }
            if (converted.isNotEmpty() && isValidLrcText(converted) && converted.contains("<")) {
                return Res(converted, base.trans, "", true)
            }
            if (isValidLrcText(plain)) {
                return Res(plain, base.trans, "", plain.contains("<"))
            }
        } catch (_: Exception) {
        }
        return if (base.lyric.isNotEmpty()) base else null
    }

    fun lyricQQ(songmidIn: String?): Res {
        if (songmidIn.isNullOrEmpty()) return Res()
        val songmid = songmidIn
        val qs = "songmid=" + AqData.enc(songmid) +
            "&pcachetime=" + System.currentTimeMillis() +
            "&g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8" +
            "&notice=0&platform=yqq.json&needNewCode=0&nobase64=1"
        fun parseClassicTxt(txt: String?): Res? {
            val d = jsonpExtractObj(txt) ?: return null
            var lyric = d.optString("lyric", "")
            var trans = d.optString("trans", "")
            if (lyric.isNotEmpty() && !lyric.contains("[")) lyric = atobSafe(lyric)
            if (trans.isNotEmpty() && !trans.contains("[")) trans = atobSafe(trans)
            if (lyric.replace(Regex("""\s+"""), "").length < 4) return null
            if (!Regex("""\[[0-9]{1,3}:[0-9]{2}""").containsMatchIn(lyric)) return null
            return Res(lyric, trans, "", lyric.contains("<"))
        }
        fun fromClassicOne(url: String): Res? {
            return try {
                parseClassicTxt(AqData.getText(url, emptyMap(), 10))
            } catch (_: Exception) {
                null
            }
        }
        fun fromPlayLyric(): Res? {
            fun body(withQrc: Boolean): String {
                val param = JSONObject()
                param.put("songMID", songmid)
                param.put("songID", 0)
                if (withQrc) {
                    param.put("qrc", 1); param.put("qrc_t", 0); param.put("lrc_t", 0); param.put("crypt", 0); param.put("type", 1)
                }
                val req = JSONObject()
                req.put("module", "music.musichallSong.PlayLyricInfo")
                req.put("method", "GetPlayLyricInfo")
                req.put("param", param)
                val comm = JSONObject()
                comm.put("ct", 11); comm.put("cv", 10030020); comm.put("uin", "0"); comm.put("format", "json")
                val payload = JSONObject()
                payload.put("comm", comm); payload.put("req_0", req)
                return payload.toString()
            }
            fun one(b: String): Res? {
                return try {
                    val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?_=" + System.currentTimeMillis() +
                        "&data=" + AqData.enc(b) + "&format=jsonp&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
                    val d = jsonpExtractObj(AqData.getText(url, emptyMap(), 10))
                    normalizeQQLyricPayloadAsync(d?.optJSONObject("req_0")?.optJSONObject("data"))
                } catch (_: Exception) {
                    null
                }
            }
            val fQ = AqData.io.submit(java.util.concurrent.Callable<Res?> { one(body(true)) })
            val fL = AqData.io.submit(java.util.concurrent.Callable<Res?> { one(body(false)) })
            val qrcRes = try { fQ.get(11, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null }
            val lrcRes = try { fL.get(11, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null }
            if (qrcRes != null && qrcRes.lyric.isNotEmpty() && (qrcRes.worded || qrcRes.lyric.contains("<"))) return qrcRes
            if (lrcRes != null && lrcRes.lyric.isNotEmpty()) return lrcRes
            if (qrcRes != null && qrcRes.lyric.isNotEmpty()) return qrcRes
            return null
        }
        // raceFirstLyric：三路并行，逐字优先、否则第一份可用
        val cs = java.util.concurrent.ExecutorCompletionService<Res?>(AqData.io)
        val tasks = ArrayList<java.util.concurrent.Future<Res?>>()
        tasks.add(cs.submit(java.util.concurrent.Callable<Res?> { fromPlayLyric() }))
        tasks.add(cs.submit(java.util.concurrent.Callable<Res?> { fromClassicOne("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?$qs") }))
        tasks.add(cs.submit(java.util.concurrent.Callable<Res?> { fromClassicOne("https://i.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?$qs") }))
        var best: Res? = null
        var left = tasks.size
        while (left > 0) {
            val f = try { cs.poll(11, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } ?: break
            left--
            val res = try { f.get() } catch (_: Exception) { null }
            if (res != null && res.lyric.isNotEmpty() && isValidLrcText(res.lyric)) {
                if (res.worded || res.lyric.contains("<")) {
                    tasks.forEach { try { it.cancel(true) } catch (_: Exception) {} }
                    return res
                }
                if (best == null) best = res
            }
        }
        return best ?: Res()
    }

    fun lyricMigu(song: JSONObject?): Res {
        try {
            if (song == null) return Res()
            val cid = song.optString("copyrightId", "").ifEmpty { song.optString("songmid", "").ifEmpty { song.optString("id", "") } }
            if (cid.isEmpty()) return Res()
            val urls = listOf(
                "https://music.migu.cn/v3/api/music/audioPlayer/getLyric?copyrightId=" + AqData.enc(cid),
                "https://app.c.nf.migu.cn/MIGUM2.0/strategy/lyric/v2.0?copyrightId=" + AqData.enc(cid)
            )
            val hdr = mapOf("Referer" to "https://music.migu.cn/", "Accept" to "application/json")
            for (u in urls) {
                val d = AqData.parseBody(AqData.getText(u, hdr, 6)) ?: continue
                var lyric = d.optString("lyric", "").ifEmpty { d.optString("lrc", "") }
                if (lyric.isEmpty()) {
                    val dd = d.optJSONObject("data")
                    if (dd != null) lyric = dd.optString("lyric", "").ifEmpty { dd.optString("lrc", "") }
                }
                if (lyric.replace(Regex("""\s+"""), "").length > 4) return Res(lyric, "")
            }
            return Res()
        } catch (_: Exception) {
            return Res()
        }
    }

    fun lyricFromSrc(platform: String, id: String?, s: JSONObject?): Res? {
        return try {
            when (platform) {
                "netease" -> lyricNetease(id)
                "kuwo" -> lyricKuwo(id)
                "kugou" -> lyricKugou(s)
                "migu" -> lyricMigu(s)
                else -> lyricQQ(id)
            }
        } catch (_: Exception) {
            null
        }
    }

    // ---------------- 匹配 ----------------

    private fun matchNorm(s: String?): String {
        return (s ?: "").lowercase()
            .replace(Regex("""[(（\[][^)）\]]*[)）\]]"""), "")
            .replace(Regex("""feat\.?|ft\.?|version|ver\.|live|remix|伴奏|纯音乐""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[^\u4e00-\u9fff\w]+"""), "")
            .trim()
    }

    /** 返回最佳候选（_sc 分数写回对象），无则 null */
    fun pickBestLyricMatch(list: List<JSONObject>, song: JSONObject?): JSONObject? {
        val name = matchNorm(song?.optString("name", ""))
        val singer0 = matchNorm(((song?.optString("artist", "") ?: "").split(Regex("""[/、,&｜|]"""))[0]))
        if (name.isEmpty()) return null
        var best: JSONObject? = null
        var bestScore = -1
        for (it in list) {
            if (it.optString("songmid", "").isEmpty() && it.optString("id", "").isEmpty()) continue
            val n = matchNorm(it.optString("name", ""))
            if (n.isEmpty()) continue
            var score = 0
            if (n == name) score += 12
            else if (n.startsWith(name) || name.startsWith(n)) score += 7
            else if (n.contains(name) || name.contains(n)) {
                val shorter = minOf(n.length, name.length)
                val longer = maxOf(n.length, name.length)
                if (shorter >= 2 && shorter.toDouble() / longer >= 0.55) score += 4 else continue
            } else continue
            val a = matchNorm(it.optString("artist", ""))
            if (singer0.isNotEmpty()) {
                if (a == singer0) score += 10
                else if (a.isNotEmpty() && (a.contains(singer0) || singer0.contains(a))) score += 5
                else score -= 3
            }
            try {
                val d0 = song?.optString("interval", "")?.toDoubleOrNull() ?: (song?.optDouble("duration", 0.0) ?: 0.0)
                val d1 = it.optString("interval", "").toDoubleOrNull() ?: it.optDouble("duration", 0.0)
                if (d0 > 30 && d1 > 30 && Math.abs(d0 - d1) <= 8) score += 3
            } catch (_: Exception) {
            }
            if (score > bestScore) {
                bestScore = score
                best = it
                try { it.put("_sc", score) } catch (_: Exception) {}
            }
        }
        if (best == null) return null
        if (bestScore < 10) return null
        if (singer0.isNotEmpty() && bestScore < 12) return null
        return best
    }

    fun alignTrans(lines: List<Line>, transLrc: String): List<String> {
        val tParsed = parseLrc(transLrc)
        if (tParsed.isEmpty()) return List(lines.size) { "" }
        return lines.map { ln ->
            var best = ""
            var bestD = 1.0
            for (tp in tParsed) {
                val dd = Math.abs(tp.t - ln.t)
                if (dd < bestD) {
                    bestD = dd
                    best = tp.text
                }
            }
            best
        }
    }

    fun meaningfulOk(lines: List<Line>): Boolean {
        if (lines.isEmpty()) return false
        val meaningful = lines.filter { ln ->
            val t = ln.text.replace(Regex("""\s+"""), "")
            t.isNotEmpty() && !Regex("""^(\d+:\d+|作词|作曲|编曲|制作人|出品|公司|版权)""").containsMatchIn(t)
        }
        return !(meaningful.size < 2 && lines.size < 4)
    }

    // ---------------- 取词管线（loadLyrics 移植） ----------------

    class Outcome(
        val lines: MutableList<Line>,
        val platTrans: List<String>,
        val res: Res,
        val srcPlat: String
    )

    fun srcOfSong(song: JSONObject?): String {
        var src = (song?.optString("source", "") ?: "").ifEmpty { AqData.plat() }.lowercase()
        src = when (src) {
            "wy", "netease" -> "netease"
            "kw" -> "kuwo"
            "kg" -> "kugou"
            "mg" -> "migu"
            "tx" -> "qq"
            else -> src
        }
        return src
    }

    private fun searchByPlat(plat: String, name: String): List<JSONObject> {
        return try {
            when (plat) {
                "netease" -> AqData.searchNetease(name, 1)
                "kuwo" -> AqData.searchKuwo(name, 1)
                "kugou" -> AqData.searchKugou(name, 1)
                "migu" -> AqData.searchMigu(name, 1)
                else -> AqData.searchQQ(name)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** loadLyrics 主管线；isStale() 为真时尽快放弃（返回 null 表示作废） */
    fun fetchForSong(song: JSONObject, isStale: () -> Boolean): Outcome? {
        val src = srcOfSong(song)
        val mid = song.optString("songmid", "").ifEmpty { song.optString("id", "") }
        val name = song.optString("name", "")
        var res: Res? = null
        if (mid.isNotEmpty()) {
            res = lyricFromSrc(src, mid, song)
            if (isStale()) return null
        }
        if ((res == null || res.lyric.isEmpty()) && name.isNotEmpty()) {
            try {
                val relist = searchByPlat(src, name)
                if (isStale()) return null
                val bestSame = pickBestLyricMatch(relist, song)
                val bm = bestSame?.optString("songmid", "")?.ifEmpty { bestSame.optString("id", "") } ?: ""
                if (bm.isNotEmpty() && bm != mid) {
                    res = lyricFromSrc(src, bm, bestSame)
                    if (isStale()) return null
                }
            } catch (_: Exception) {
            }
        }
        if ((res == null || res.lyric.isEmpty()) && name.isNotEmpty()) {
            try {
                val fbPlats = listOf("qq", "netease", "kuwo", "kugou", "migu").filter { it != src }
                val cs = java.util.concurrent.ExecutorCompletionService<Pair<String, JSONObject?>?>(AqData.io)
                val futs = ArrayList<java.util.concurrent.Future<Pair<String, JSONObject?>?>>()
                for (plat in fbPlats) {
                    futs.add(cs.submit(java.util.concurrent.Callable<Pair<String, JSONObject?>?> {
                        val list = searchByPlat(plat, name)
                        var best = pickBestLyricMatch(list, song)
                        if (best == null && list.isNotEmpty()) best = list[0]
                        Pair(plat, best)
                    }))
                }
                val packs = ArrayList<Pair<String, JSONObject?>>()
                var left = futs.size
                while (left > 0) {
                    val f = try { cs.poll(12, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } ?: break
                    left--
                    val v = try { f.get() } catch (_: Exception) { null }
                    if (v != null) packs.add(v)
                }
                if (isStale()) return null
                packs.sortByDescending { it.second?.optInt("_sc", 0) ?: 0 }
                for ((plat, best) in packs) {
                    if (best == null) continue
                    val fid = best.optString("songmid", "").ifEmpty { best.optString("id", "").ifEmpty { best.optString("hash", "") } }
                    if (fid.isEmpty() && plat != "kugou") continue
                    val r2 = try {
                        lyricFromSrc(plat, fid, best)
                    } catch (_: Exception) {
                        null
                    }
                    if (isStale()) return null
                    if (r2 != null && r2.lyric.replace(Regex("""\s+"""), "").length >= 4) {
                        res = r2
                        break
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (res == null) res = Res()
        try {
            res = normalizeLyricPayload(res)
        } catch (_: Exception) {
        }
        val lines = parseLrc(res.lyric)
        if (!meaningfulOk(lines)) {
            return Outcome(ArrayList(), List(0) { "" }, res, src)
        }
        // 平台自带译文对齐
        var platTrans: List<String> = List(lines.size) { "" }
        try {
            if (res.trans.isNotEmpty()) {
                val aligned = alignTrans(lines, res.trans)
                if (aligned.isNotEmpty()) platTrans = aligned
            }
        } catch (_: Exception) {
        }
        // 跨平台补译文（网易 tlyric）
        try {
            val hasPT = platTrans.any { it.trim().isNotEmpty() }
            if (!hasPT && src != "netease" && name.isNotEmpty()) {
                val allTx = lines.joinToString("") { it.text }
                val cjk = allTx.count { it in '\u4e00'..'\u9fff' }
                val tot = allTx.replace(Regex("""\s+"""), "").length
                if (!(tot > 0 && cjk.toDouble() / tot > 0.5)) {
                    if (isStale()) return null
                    val neList = searchByPlat("netease", name)
                    if (isStale()) return null
                    val neBest = pickBestLyricMatch(neList, song)
                    val neId = neBest?.optString("songmid", "")?.ifEmpty { neBest.optString("id", "") } ?: ""
                    if (neId.isNotEmpty()) {
                        val neRes = lyricNetease(neId)
                        if (isStale()) return null
                        if (neRes != null && neRes.trans.isNotEmpty()) {
                            val aligned = alignTrans(lines, neRes.trans)
                            if (aligned.isNotEmpty()) platTrans = aligned
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return Outcome(lines, platTrans, res, src)
    }

    /** 逐字升级（upgradeToWordedLyric 移植）：单站 4.5s、总 5.5s，谁先逐字谁赢 */
    fun upgradeWorded(song: JSONObject, current: Res, isStale: () -> Boolean): Res? {
        try {
            if (isWordedLyricRes(current)) return current
            val name = song.optString("name", "").trim()
            if (name.isEmpty()) return current
            var plats = listOf("netease", "qq", "kugou")
            val src0 = (song.optString("source", "")).lowercase()
            plats = when (src0) {
                "wy", "netease" -> listOf("netease", "qq", "kugou")
                "tx", "qq" -> listOf("qq", "netease", "kugou")
                "kg", "kugou" -> listOf("kugou", "netease", "qq")
                "kw", "kuwo" -> listOf("kuwo", "netease", "qq")
                "mg", "migu" -> listOf("migu", "netease", "qq")
                else -> plats
            }
            val cs = java.util.concurrent.ExecutorCompletionService<Res?>(AqData.io)
            val futs = ArrayList<java.util.concurrent.Future<Res?>>()
            for (plat in plats) {
                futs.add(cs.submit(java.util.concurrent.Callable<Res?> {
                    val t0 = System.currentTimeMillis()
                    fun over(): Boolean = System.currentTimeMillis() - t0 > 4500
                    val list = searchByPlat(plat, name)
                    if (over() || isStale()) return@Callable null
                    var bestSong = pickBestLyricMatch(list, song)
                    if (bestSong == null && list.isNotEmpty()) bestSong = list[0]
                    if (bestSong == null) return@Callable null
                    val id = bestSong.optString("songmid", "").ifEmpty { bestSong.optString("id", "") }
                    var ly = lyricFromSrc(plat, id, bestSong) ?: return@Callable null
                    if (over()) return@Callable null
                    ly = normalizeLyricPayload(ly)
                    if (isWordedLyricRes(ly)) ly else null
                }))
            }
            val deadline = System.currentTimeMillis() + 5500
            var left = futs.size
            while (left > 0) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) break
                val f = try { cs.poll(remain, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) { null } ?: break
                left--
                val v = try { f.get() } catch (_: Exception) { null }
                if (isWordedLyricRes(v)) {
                    futs.forEach { try { it.cancel(true) } catch (_: Exception) {} }
                    return v
                }
            }
            return current
        } catch (_: Exception) {
            return current
        }
    }

    // ---------------- 跨站重匹配（rematchLyrics 候选池移植） ----------------

    class Cand(val plat: String, val item: JSONObject, val key: String, var score: Int)

    fun candKey(plat: String, item: JSONObject?): String {
        val id = item?.optString("songmid", "")?.ifEmpty {
            item.optString("mid", "").ifEmpty {
                item.optString("id", "").ifEmpty {
                    item.optString("rid", "").ifEmpty { item.optString("hash", "") }
                }
            }
        } ?: ""
        return "$plat:$id"
    }

    private fun sameNameArtist(it: JSONObject?, song0: JSONObject): Boolean {
        if (it == null) return false
        val n0 = matchNorm(song0.optString("name", ""))
        val n1 = matchNorm(it.optString("name", ""))
        if (n0.isEmpty() || n1.isEmpty()) return false
        if (n0 != n1 && !n0.contains(n1) && !n1.contains(n0)) return false
        val a0 = matchNorm((song0.optString("artist", "").split(Regex("""[/、,&｜|]"""))[0]))
        val a1 = matchNorm((it.optString("artist", "").split(Regex("""[/、,&｜|]"""))[0]))
        if (a0.isEmpty()) return true
        if (a1.isEmpty()) return true
        return a0 == a1 || a0.contains(a1) || a1.contains(a0)
    }

    private fun scoreItem(it: JSONObject, song0: JSONObject, plat: String, cur: String): Int {
        var sc = if (it.has("_sc")) it.optInt("_sc", 0) else 0
        if (sc == 0) {
            val b = pickBestLyricMatch(listOf(it), song0)
            sc = b?.optInt("_sc", 0) ?: 0
        }
        if (plat == cur) sc += 1
        return sc
    }

    fun buildRematchPool(song: JSONObject): List<Cand> {
        val kw = (song.optString("name", "") + " " + song.optString("artist", "")).trim()
        val kw2 = song.optString("name", "").trim()
        var plats = listOf("qq", "netease", "kuwo", "kugou", "migu")
        val cur = srcOfSong(song)
        plats = listOf(cur) + plats.filter { it != cur }
        val cs = java.util.concurrent.ExecutorCompletionService<Pair<String, List<JSONObject>>?>(AqData.io)
        val futs = ArrayList<java.util.concurrent.Future<Pair<String, List<JSONObject>>?>>()
        for (plat in plats) {
            futs.add(cs.submit(java.util.concurrent.Callable<Pair<String, List<JSONObject>>?> {
                var list = searchByPlat(plat, kw)
                if (list.isEmpty() && kw2.isNotEmpty() && kw2 != kw) {
                    list = searchByPlat(plat, kw2)
                }
                Pair(plat, list)
            }))
        }
        val packs = ArrayList<Pair<String, List<JSONObject>>>()
        var left = futs.size
        while (left > 0) {
            val f = try { cs.poll(15, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } ?: break
            left--
            val v = try { f.get() } catch (_: Exception) { null }
            if (v != null) packs.add(v)
        }
        val candidates = ArrayList<Cand>()
        val seen = HashSet<String>()
        for ((plat, list) in packs) {
            for (it in list) {
                if (!sameNameArtist(it, song)) continue
                val ck = candKey(plat, it)
                if (ck.isEmpty() || ck.endsWith(":") || seen.contains(ck)) continue
                val id = it.optString("songmid", "").ifEmpty {
                    it.optString("mid", "").ifEmpty {
                        it.optString("id", "").ifEmpty { it.optString("rid", "").ifEmpty { it.optString("hash", "") } }
                    }
                }
                if (id.isEmpty() && plat != "kugou") continue
                seen.add(ck)
                candidates.add(Cand(plat, it, ck, scoreItem(it, song, plat, cur)))
            }
        }
        if (candidates.size < 2) {
            for ((plat, list) in packs) {
                for (it in list.take(8)) {
                    val ck = candKey(plat, it)
                    if (ck.isEmpty() || ck.endsWith(":") || seen.contains(ck)) continue
                    val id = it.optString("songmid", "").ifEmpty {
                        it.optString("mid", "").ifEmpty {
                            it.optString("id", "").ifEmpty { it.optString("rid", "").ifEmpty { it.optString("hash", "") } }
                        }
                    }
                    if (id.isEmpty() && plat != "kugou") continue
                    val n0 = song.optString("name", "").lowercase().replace(Regex("""\s+"""), "")
                    val n1 = it.optString("name", "").lowercase().replace(Regex("""\s+"""), "")
                    if (n0.isEmpty() || n1.isEmpty()) continue
                    if (n0 != n1 && !n0.contains(n1) && !n1.contains(n0)) continue
                    seen.add(ck)
                    candidates.add(Cand(plat, it, ck, scoreItem(it, song, plat, cur)))
                }
            }
        }
        candidates.sortByDescending { it.score }
        val mid0 = song.optString("songmid", "").ifEmpty { song.optString("mid", "").ifEmpty { song.optString("id", "") } }
        if (mid0.isNotEmpty()) {
            val selfKey = candKey(cur, song)
            val hasSelf = candidates.any { it.key == selfKey }
            if (!hasSelf) {
                candidates.add(0, Cand(cur, song, selfKey, 99))
            } else {
                candidates.sortWith(compareByDescending<Cand> { it.key == selfKey }.thenByDescending { it.score })
            }
        }
        return candidates
    }

    fun lyricForCand(cand: Cand): Res? {
        val item = cand.item
        val id = item.optString("songmid", "").ifEmpty {
            item.optString("mid", "").ifEmpty {
                item.optString("id", "").ifEmpty { item.optString("rid", "").ifEmpty { item.optString("hash", "") } }
            }
        }
        if (id.isEmpty() && cand.plat != "kugou") return null
        return lyricFromSrc(cand.plat, id, item)
    }

    fun lrcQuality(lrc: String?): Int {
        val lines = parseLrc(lrc ?: "")
        if (lines.isEmpty()) return 0
        if (!meaningfulOk(lines)) return 0
        return lines.count { ln ->
            val t = ln.text.replace(Regex("""\s+"""), "")
            t.isNotEmpty() && !Regex("""^(\d+:\d+|作词|作曲|编曲|制作人|出品|公司|版权)""").containsMatchIn(t)
        }
    }
}

