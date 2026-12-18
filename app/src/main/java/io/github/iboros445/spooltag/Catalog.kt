package io.github.iboros445.spooltag

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

class Material(val category: String, val name: String) {
    val colors = mutableListOf<FColor>()
}

class FColor(
    val material: Material,
    val name: String,
    val hex: List<String>,
    val type: String,
    val variant: String,
    val materialId: String,
    val nozzleMin: Int,
    val nozzleMax: Int,
    val bed: Int,
    val dryTemp: Int,
    val dryHours: Int,
) {
    val dumps = mutableListOf<DumpRef>()
    val swatch: List<Color> get() = hex.map(::hexColor)
    val title: String get() = "${material.name} · $name"
}

/** One genuine tag dump from the library: [n] is its 1-based position within its colour. */
class DumpRef(val color: FColor, val n: Int, val index: Int, val uid: String)

fun hexColor(h: String): Color = Color(0xFF000000L or (h.take(6).toLongOrNull(16) ?: 0x888888L))

class Catalog(val materials: List<Material>, private val blob: ByteArray, val rev: String) {
    val refs: List<DumpRef> = materials.flatMap { m -> m.colors.flatMap { it.dumps } }
    val byUid: Map<String, DumpRef> = refs.associateBy { it.uid }
    val byIndex: Map<Int, DumpRef> = refs.associateBy { it.index }
    val categories: List<String> = materials.map { it.category }.distinct()

    fun dump(i: Int): ByteArray = blob.copyOfRange(i * 1024, i * 1024 + 1024)

    companion object {
        fun load(ctx: Context): Catalog {
            val json = JSONObject(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() })
            val blob = ctx.assets.open("dumps.bin").use { it.readBytes() }
            val mats = mutableListOf<Material>()
            val arr = json.getJSONArray("materials")
            for (i in 0 until arr.length()) {
                val mj = arr.getJSONObject(i)
                val m = Material(mj.getString("category"), mj.getString("name"))
                val cs = mj.getJSONArray("colors")
                for (j in 0 until cs.length()) {
                    val c = cs.getJSONObject(j)
                    val hx = c.getJSONArray("hex")
                    val fc = FColor(
                        m, c.getString("name"), List(hx.length()) { hx.getString(it) },
                        c.optString("type"), c.optString("variant"), c.optString("materialId"),
                        c.optInt("nozzleMin"), c.optInt("nozzleMax"), c.optInt("bed"),
                        c.optInt("dryTemp"), c.optInt("dryHours"),
                    )
                    val ds = c.getJSONArray("dumps")
                    for (k in 0 until ds.length()) {
                        val d = ds.getJSONObject(k)
                        fc.dumps += DumpRef(fc, k + 1, d.getInt("i"), d.getString("u"))
                    }
                    m.colors += fc
                }
                mats += m
            }
            return Catalog(mats, blob, json.optString("rev"))
        }
    }
}

class HistoryEntry(
    val time: Long, val index: Int, val uid: String, val title: String, val hex: String,
    val ams: AmsSafety = AmsSafety.UNKNOWN,
)

/** Which dumps are already on a sticker (so each spool gets its own UID), plus a write log. */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("spooltag", Context.MODE_PRIVATE)

    var used by mutableStateOf(
        p.getStringSet("used", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
    )
        private set

    var history by mutableStateOf(loadHistory())
        private set

    fun setUsed(i: Int, u: Boolean) {
        used = if (u) used + i else used - i
        p.edit().putStringSet("used", used.map { it.toString() }.toSet()).apply()
    }

    fun add(e: HistoryEntry) = saveHistory(listOf(e) + history)

    fun setAms(uid: String, ams: AmsSafety) = saveHistory(history.map {
        if (it.uid == uid) HistoryEntry(it.time, it.index, it.uid, it.title, it.hex, ams) else it
    })

    private fun saveHistory(h: List<HistoryEntry>) {
        history = h
        val a = JSONArray()
        h.forEach {
            a.put(JSONObject().put("t", it.time).put("i", it.index).put("u", it.uid)
                .put("title", it.title).put("hex", it.hex).put("ams", it.ams.name))
        }
        p.edit().putString("history", a.toString()).apply()
    }

    private fun loadHistory(): List<HistoryEntry> = runCatching {
        val a = JSONArray(p.getString("history", "[]"))
        List(a.length()) {
            val o = a.getJSONObject(it)
            HistoryEntry(
                o.getLong("t"), o.getInt("i"), o.getString("u"), o.getString("title"), o.getString("hex"),
                runCatching { AmsSafety.valueOf(o.optString("ams")) }.getOrDefault(AmsSafety.UNKNOWN),
            )
        }
    }.getOrDefault(emptyList())
}
