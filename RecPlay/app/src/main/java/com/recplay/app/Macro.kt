package com.recplay.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One recorded action.
 *  type "click"  : tap on an element (found again by id / text on playback)
 *  type "scroll" : a scroll of (dx, dy) around the point (x, y)
 *  type "text"   : the full text typed into a field
 */
data class Step(
    val type: String,
    var delayMs: Long,
    val pkg: String = "",
    val text: String = "",
    val desc: String = "",
    val viewId: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val dx: Int = 0,
    val dy: Int = 0,
    var value: String = ""
) {
    val label: String
        get() = if (text.isNotBlank()) text else desc

    fun toJson(): JSONObject = JSONObject()
        .put("type", type)
        .put("delayMs", delayMs)
        .put("pkg", pkg)
        .put("text", text)
        .put("desc", desc)
        .put("viewId", viewId)
        .put("x", x)
        .put("y", y)
        .put("dx", dx)
        .put("dy", dy)
        .put("value", value)

    companion object {
        fun fromJson(o: JSONObject) = Step(
            type = o.optString("type"),
            delayMs = o.optLong("delayMs", 0),
            pkg = o.optString("pkg"),
            text = o.optString("text"),
            desc = o.optString("desc"),
            viewId = o.optString("viewId"),
            x = o.optInt("x"),
            y = o.optInt("y"),
            dx = o.optInt("dx"),
            dy = o.optInt("dy"),
            value = o.optString("value")
        )
    }
}

/** Saves each macro as one small JSON file inside the app's private storage. */
object MacroStore {
    private fun dir(c: Context): File = File(c.filesDir, "macros").apply { mkdirs() }

    private fun safe(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "macro" }

    private fun file(c: Context, name: String) = File(dir(c), safe(name) + ".json")

    /** Names, newest first. */
    fun list(c: Context): List<String> =
        dir(c).listFiles { f -> f.extension == "json" }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.nameWithoutExtension }
            ?: emptyList()

    fun save(c: Context, name: String, steps: List<Step>) {
        val arr = JSONArray()
        steps.forEach { arr.put(it.toJson()) }
        val obj = JSONObject().put("version", 1).put("steps", arr)
        file(c, name).writeText(obj.toString())
    }

    fun load(c: Context, name: String): List<Step>? {
        return try {
            val f = file(c, name)
            if (!f.exists()) return null
            val arr = JSONObject(f.readText()).getJSONArray("steps")
            (0 until arr.length()).map { Step.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            null
        }
    }

    fun delete(c: Context, name: String) {
        file(c, name).delete()
    }

    fun rename(c: Context, old: String, new: String): Boolean {
        val src = file(c, old)
        val dst = file(c, new)
        if (!src.exists() || dst.exists()) return false
        return src.renameTo(dst)
    }

    fun cleanName(name: String): String = safe(name)
}
