package com.sivmusic.android.data.innertube

import org.json.JSONArray
import org.json.JSONObject

/**
 * Small helpers over org.json. All reads tolerate missing keys and JSON nulls so responses can be
 * parsed from either Android's JSONObject or the reference implementation used in JVM tests.
 */
object Json {
    fun parse(raw: String?): JSONObject? = try {
        if (raw.isNullOrBlank()) null else JSONObject(raw)
    } catch (_: Throwable) {
        null
    }
}

fun JSONObject.str(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return when (val v = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> v
        is Number, is Boolean -> v.toString()
        else -> null
    }
}

fun JSONObject.int(key: String): Int? = when (val v = opt(key)) {
    is Number -> v.toInt()
    is String -> v.toIntOrNull()
    else -> null
}

fun JSONObject.long(key: String): Long? = when (val v = opt(key)) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull()
    else -> null
}

fun JSONObject.dbl(key: String): Double? = when (val v = opt(key)) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}

fun JSONObject.bool(key: String): Boolean? = when (val v = opt(key)) {
    is Boolean -> v
    is String -> v.toBooleanStrictOrNull()
    else -> null
}

fun JSONObject.obj(key: String): JSONObject? = optJSONObject(key)
fun JSONObject.arr(key: String): JSONArray? = optJSONArray(key)

fun JSONArray.objects(): List<JSONObject> {
    val out = ArrayList<JSONObject>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { out += it }
    return out
}

/** Recursively collect every object value stored under [key]. */
fun findAll(root: JSONObject?, key: String): List<JSONObject> {
    val out = ArrayList<JSONObject>()
    walk(root, key, shallow = false, out)
    return out
}

/** Recursively collect every array value stored under [key]. */
fun findAllArrays(root: JSONObject?, key: String): List<JSONArray> {
    val out = ArrayList<JSONArray>()
    fun walk(node: Any?) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = node.opt(k)
                    if (k == key && v is JSONArray) out += v
                    walk(v)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
        }
    }
    walk(root)
    return out
}

/** Like [findAll], but does not descend into a subtree once it matched [key]. */
fun findAllShallow(root: JSONObject?, key: String): List<JSONObject> {
    val out = ArrayList<JSONObject>()
    walk(root, key, shallow = true, out)
    return out
}

private fun walk(node: Any?, key: String, shallow: Boolean, out: MutableList<JSONObject>) {
    when (node) {
        is JSONObject -> {
            val keys = node.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val child = node.opt(k)
                if (k == key) {
                    if (child is JSONObject) out += child
                    if (!shallow) walk(child, key, shallow, out)
                } else {
                    walk(child, key, shallow, out)
                }
            }
        }
        is JSONArray -> {
            for (i in 0 until node.length()) walk(node.opt(i), key, shallow, out)
        }
    }
}

/** Depth-first first string value stored under [key]. */
fun findFirstStr(root: Any?, key: String): String? {
    when (root) {
        is JSONObject -> {
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = root.opt(k)
                if (k == key && v is String) return v
                findFirstStr(v, key)?.let { return it }
            }
        }
        is JSONArray -> {
            for (i in 0 until root.length()) findFirstStr(root.opt(i), key)?.let { return it }
        }
    }
    return null
}

/** Depth-first first JSONObject value stored under [key]. */
fun findFirstObj(root: Any?, key: String): JSONObject? {
    when (root) {
        is JSONObject -> {
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = root.opt(k)
                if (k == key && v is JSONObject) return v
                findFirstObj(v, key)?.let { return it }
            }
        }
        is JSONArray -> {
            for (i in 0 until root.length()) findFirstObj(root.opt(i), key)?.let { return it }
        }
    }
    return null
}

/** Join all `runs[].text` in a `{ runs: [...] }` object (or its `simpleText`). */
fun runsText(v: Any?): String? {
    val o = v as? JSONObject ?: return null
    val runs = o.optJSONArray("runs")
    if (runs != null) {
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            runs.optJSONObject(i)?.str("text")?.let { sb.append(it) }
        }
        if (sb.isNotEmpty()) return sb.toString()
    }
    return o.str("simpleText")?.takeIf { it.isNotEmpty() }
}

/** Read `{ simpleText }` or `{ runs: [...] }`. */
fun textOrRuns(v: Any?): String? {
    val o = v as? JSONObject ?: return null
    return o.str("simpleText") ?: runsText(o)?.takeIf { it.isNotEmpty() }
}

/** The deepest / last `thumbnails[]` URL under this node. */
fun lastThumbnail(node: JSONObject?): String? {
    node ?: return null
    val arr = node.optJSONArray("thumbnails")
    if (arr != null) {
        val last = arr.optJSONObject(arr.length() - 1)
        last?.str("url")?.let { return it }
    }
    val keys = node.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        when (val v = node.opt(k)) {
            is JSONObject -> lastThumbnail(v)?.let { return it }
            is JSONArray -> for (i in 0 until v.length()) {
                val child = v.optJSONObject(i)
                if (child != null) lastThumbnail(child)?.let { return it }
            }
        }
    }
    return null
}

/** First `continuationCommand.token`, else legacy `nextContinuationData.continuation`. */
fun continuationToken(root: JSONObject?): String? {
    root ?: return null
    findFirstStr(root, "token")?.let { token ->
        // Only trust a token that actually sits on a continuationCommand.
        if (findAll(root, "continuationCommand").any { it.str("token") == token }) return token
    }
    findFirstStr(root, "continuation")?.let { c ->
        if (findAll(root, "nextContinuationData").any { it.str("continuation") == c }) return c
    }
    return null
}
