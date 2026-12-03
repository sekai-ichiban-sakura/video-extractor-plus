package com.sekai.videosaver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 浏览历史：按 URL 去重，最近访问排最前，最多留 200 条 */
object HistoryStore {

    private const val PREFS = "history_v1"
    private const val KEY = "entries"
    private const val MAX = 200

    data class Entry(val url: String, val title: String, val at: Long)

    fun add(context: Context, url: String, title: String) {
        if (url.isEmpty()) return
        if (url.startsWith("file://") || url.startsWith("about:")) return
        val list = all(context).toMutableList()
        list.removeAll { it.url == url }
        list.add(0, Entry(url, title.ifBlank { url }, System.currentTimeMillis()))
        while (list.size > MAX) list.removeAt(list.size - 1)
        save(context, list)
    }

    fun all(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<Entry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    Entry(
                        o.optString("url"),
                        o.optString("title"),
                        o.optLong("at")
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun save(context: Context, list: List<Entry>) {
        try {
            val arr = JSONArray()
            list.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("url", e.url)
                        put("title", e.title)
                        put("at", e.at)
                    }
                )
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, arr.toString()).apply()
        } catch (e: Exception) {
        }
    }
}
