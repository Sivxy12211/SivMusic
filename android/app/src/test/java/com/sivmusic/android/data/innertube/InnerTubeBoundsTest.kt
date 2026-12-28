package com.sivmusic.android.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class InnerTubeBoundsTest {
    private fun client(): YouTubeClient = YouTubeClient(
        key = ClientRegistry.METADATA_CLIENT,
        clientName = "WEB_REMIX",
        clientVersion = "1.20260101.01.00",
        clientId = "67",
        userAgent = "test-agent",
    )

    private fun innerTube(responseBody: () -> String): InnerTube {
        val interceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(responseBody().toResponseBody("application/json".toMediaType()))
                .build()
        }
        val http = OkHttpClient.Builder().addInterceptor(interceptor).build()
        return InnerTube(
            http = http,
            clients = mapOf(ClientRegistry.METADATA_CLIENT to client()),
            io = Dispatchers.IO,
            baseUrl = "https://example.invalid/youtubei/v1/",
        )
    }

    @Test
    fun oversizedResponseIsRejected() {
        val oversized = "x".repeat(8 * 1024 * 1024 + 1)
        val tube = innerTube { oversized }
        try {
            runBlocking { tube.browse(browseId = "UC123") }
            fail("expected InnerTubeException")
        } catch (e: InnerTubeException) {
            assertTrue(e.message.orEmpty().contains("Response too large"))
            assertEquals(200, e.code)
        }
    }

    @Test
    fun responseAtCapStillParses() {
        // {"a":"<padding>"} is exactly 8 bytes larger than the padding.
        val padding = 8 * 1024 * 1024 - 8
        val body = "{\"a\":\"" + "x".repeat(padding) + "\"}"
        val tube = innerTube { body }
        val parsed = runBlocking { tube.browse(browseId = "UC123") }
        assertEquals('x', parsed.optString("a").first())
    }
}
