package com.suantangyu.player

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 3.102.0：原生存储（数据本地化第五批·存储接管）——aq_* 全部键值的
 * 壳侧持有者。数据页开机时经 BaoBus.storageDump 同步拉取并灌回它的
 * localStorage（壳里没有的键＝不存在，页面旧值被清掉），页面之后
 * 的每次 aq_* 写入经 Storage.prototype 钩子同步回这里。页面代码
 * 本身不改读写方式，localStorage 退化为壳存储的镜像缓存。
 * 旧数据按 cheng 2026-12-05 的决定不迁移：本存储从空开始，页面
 * 旧值在首次接管开机时被清掉。
 */
object NativeStorage {

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs == null) {
            prefs = ctx.applicationContext.getSharedPreferences("aq_storage_native", Context.MODE_PRIVATE)
        }
    }

    fun dumpJson(): String {
        val p = prefs ?: return "{}"
        val o = JSONObject()
        try {
            for ((k, v) in p.all) {
                // AI 创作的 key 与作品只存壳侧，不灌给数据页镜像
                if (k == "aq_suno_key" || k == "aq_create_works") continue
                if (v is String) o.put(k, v)
            }
        } catch (_: Exception) {
        }
        return o.toString()
    }

    fun get(key: String): String? {
        val p = prefs ?: return null
        return try {
            p.getString(key, null)
        } catch (_: Exception) {
            null
        }
    }

    fun set(key: String, value: String) {
        val p = prefs ?: return
        try {
            p.edit().putString(key, value).apply()
        } catch (_: Exception) {
        }
    }

    fun del(key: String) {
        val p = prefs ?: return
        try {
            p.edit().remove(key).apply()
        } catch (_: Exception) {
        }
    }
}
