package com.sivmusic.android.data.innertube

import android.content.Context
import org.json.JSONObject

/**
 * A YouTube client identity loaded from `assets/clients.json` (config, never hard-coded at the
 * call site). Mirrors `crates/innertube/src/clients.rs`.
 */
data class YouTubeClient(
    val key: String,
    val clientName: String,
    val clientVersion: String,
    /** Numeric client id sent as `x-youtube-client-name` (as a string). */
    val clientId: String,
    val userAgent: String,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: String? = null,
    val buildId: String? = null,
    val cronetVersion: String? = null,
    val packageName: String? = null,
    val friendlyName: String? = null,
    val loginSupported: Boolean = false,
    val loginRequired: Boolean = false,
    val useSignatureTimestamp: Boolean = false,
    val isEmbedded: Boolean = false,
    val useWebPoTokens: Boolean = false,
) {
    fun toContextClient(visitorData: String?, gl: String = "US", hl: String = "en"): JSONObject =
        JSONObject().apply {
            put("clientName", clientName)
            put("clientVersion", clientVersion)
            osName?.let { put("osName", it) }
            osVersion?.let { put("osVersion", it) }
            deviceMake?.let { put("deviceMake", it) }
            deviceModel?.let { put("deviceModel", it) }
            androidSdkVersion?.let { put("androidSdkVersion", it) }
            put("gl", gl)
            put("hl", hl)
            if (!visitorData.isNullOrEmpty()) put("visitorData", visitorData)
        }

    fun toContext(visitorData: String?, gl: String = "US", hl: String = "en"): JSONObject =
        JSONObject().apply {
            put("client", toContextClient(visitorData, gl, hl))
            if (isEmbedded) put("thirdParty", JSONObject().put("embedUrl", ""))
            put("request", JSONObject().apply {
                put("internalExperimentFlags", org.json.JSONArray())
                put("useSsl", true)
            })
            put("user", JSONObject().put("lockedSafetyMode", false))
        }

    companion object {
        fun fromJson(key: String, o: JSONObject): YouTubeClient = YouTubeClient(
            key = key,
            clientName = o.str("clientName") ?: key,
            clientVersion = o.str("clientVersion").orEmpty(),
            clientId = o.str("clientId").orEmpty(),
            userAgent = o.str("userAgent").orEmpty(),
            osName = o.str("osName"),
            osVersion = o.str("osVersion"),
            deviceMake = o.str("deviceMake"),
            deviceModel = o.str("deviceModel"),
            androidSdkVersion = o.str("androidSdkVersion"),
            buildId = o.str("buildId"),
            cronetVersion = o.str("cronetVersion"),
            packageName = o.str("packageName"),
            friendlyName = o.str("friendlyName"),
            loginSupported = o.bool("loginSupported") ?: false,
            loginRequired = o.bool("loginRequired") ?: false,
            useSignatureTimestamp = o.bool("useSignatureTimestamp") ?: false,
            isEmbedded = o.bool("isEmbedded") ?: false,
            useWebPoTokens = o.bool("useWebPoTokens") ?: false,
        )
    }
}

object ClientRegistry {
    const val METADATA_CLIENT = "WEB_REMIX"
    const val LYRICS_TIMED_CLIENT = "IOS_MUSIC"
    /** Player fallback chain; `VISIONOS_1_02` is asked only after `VISIONOS` refuses. */
    val STREAM_FALLBACK_ORDER = listOf("VISIONOS", "VISIONOS_1_02", "TVHTML5_SIMPLY")

    fun parse(jsonText: String): Map<String, YouTubeClient> {
        val root = Json.parse(jsonText) ?: return emptyMap()
        val out = LinkedHashMap<String, YouTubeClient>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = root.optJSONObject(k) ?: continue
            out[k] = YouTubeClient.fromJson(k, o)
        }
        return out
    }

    fun fromAssets(context: Context): Map<String, YouTubeClient> =
        context.assets.open("clients.json").bufferedReader().use { parse(it.readText()) }
}
