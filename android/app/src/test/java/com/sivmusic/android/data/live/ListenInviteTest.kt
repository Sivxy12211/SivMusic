package com.sivmusic.android.data.live

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenInviteTest {

    // ---------------------------------------------------------------------
    // normalizeUrl
    // ---------------------------------------------------------------------

    @Test
    fun normalizeUrlKeepsWsAndWss() {
        assertEquals("wss://example.com/ws", ListenTogetherClient.normalizeUrl("wss://example.com/ws"))
        assertEquals("ws://localhost:8080/ws", ListenTogetherClient.normalizeUrl("ws://localhost:8080/ws"))
        assertEquals("wss://example.com/ws?x=1", ListenTogetherClient.normalizeUrl("wss://example.com/ws?x=1"))
        assertEquals("wss://[::1]:8443/ws", ListenTogetherClient.normalizeUrl("wss://[::1]:8443/ws"))
    }

    @Test
    fun normalizeUrlMapsHttpSchemesToWebSocketSchemes() {
        assertEquals("wss://example.com", ListenTogetherClient.normalizeUrl("https://example.com"))
        assertEquals("ws://example.com/ws", ListenTogetherClient.normalizeUrl("http://example.com/ws"))
        assertEquals("wss://sync.sivmusic.app/ws", ListenTogetherClient.normalizeUrl("https://sync.sivmusic.app/ws"))
    }

    @Test
    fun normalizeUrlIsCaseInsensitiveForSchemes() {
        assertEquals("WSS://Example.com/ws", ListenTogetherClient.normalizeUrl("WSS://Example.com/ws"))
        assertEquals("WS://Example.com/ws", ListenTogetherClient.normalizeUrl("WS://Example.com/ws"))
        assertEquals("wss://Example.com/ws", ListenTogetherClient.normalizeUrl("HtTpS://Example.com/ws"))
        assertEquals("ws://Example.com/ws", ListenTogetherClient.normalizeUrl("HtTp://Example.com/ws"))
        assertEquals("wss://Example.com", ListenTogetherClient.normalizeUrl("HTTPS://Example.com"))
    }

    @Test
    fun normalizeUrlPrefixesBareHostsWithWss() {
        assertEquals("wss://example.com", ListenTogetherClient.normalizeUrl("example.com"))
        assertEquals("wss://example.com/ws", ListenTogetherClient.normalizeUrl("  example.com/ws  "))
        assertEquals("wss://example.com:8443/ws", ListenTogetherClient.normalizeUrl("example.com:8443/ws"))
    }

    @Test
    fun normalizeUrlRejectsBlankAndMalformedInput() {
        assertNull(ListenTogetherClient.normalizeUrl(""))
        assertNull(ListenTogetherClient.normalizeUrl("   "))
        assertNull(ListenTogetherClient.normalizeUrl("wss://"))
        assertNull(ListenTogetherClient.normalizeUrl("https://"))
        assertNull(ListenTogetherClient.normalizeUrl("wss:///ws"))
        assertNull(ListenTogetherClient.normalizeUrl("wss://:8443/ws"))
        assertNull(ListenTogetherClient.normalizeUrl("wss://exa mple.com/ws"))
        assertNull(ListenTogetherClient.normalizeUrl("wss://example.com\t/ws"))
        assertNull(ListenTogetherClient.normalizeUrl("wss://example.com/\nws"))
        assertNull(ListenTogetherClient.normalizeUrl("ftp://example.com/ws"))
        assertNull(ListenTogetherClient.normalizeUrl("file:///etc/passwd"))
        assertNull(ListenTogetherClient.normalizeUrl("://example.com"))
    }

    // ---------------------------------------------------------------------
    // parse: bare codes and CODE@host
    // ---------------------------------------------------------------------

    @Test
    fun parseBareCodeTargetsDefaultServer() {
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("abcd"))
        assertEquals(ParsedInvite(null, "AB-CD"), ListenInvite.parse("  ab-cd  "))
        assertEquals(ParsedInvite(null, "7X9Q"), ListenInvite.parse("7x9q"))
    }

    @Test
    fun parseCodeAtHostImpliesWssAndWsPath() {
        assertEquals(ParsedInvite("wss://example.com/ws", "ABCD"), ListenInvite.parse("abcd@example.com"))
        assertEquals(ParsedInvite("wss://example.com/ws", "ABCD"), ListenInvite.parse("ABCD@example.com/ws"))
        assertEquals(ParsedInvite("wss://example.com:8443/ws", "ABCD"), ListenInvite.parse("abcd@example.com:8443"))
        assertEquals(ParsedInvite("wss://example.com/custom", "ABCD"), ListenInvite.parse("abcd@example.com/custom"))
        assertEquals(ParsedInvite("wss://example.com/ws?x=1", "ABCD"), ListenInvite.parse("abcd@example.com/ws?x=1"))
    }

    @Test
    fun parseCodeAtExplicitSchemes() {
        assertEquals(ParsedInvite("wss://example.com/ws", "ABCD"), ListenInvite.parse("abcd@wss://example.com"))
        assertEquals(ParsedInvite("wss://example.com/ws", "ABCD"), ListenInvite.parse("abcd@wss://example.com/ws"))
        assertEquals(ParsedInvite("ws://localhost:9000/ws", "ABCD"), ListenInvite.parse("abcd@ws://localhost:9000"))
        assertEquals(ParsedInvite("ws://localhost:9000/ws", "ABCD"), ListenInvite.parse("abcd@ws://localhost:9000/ws"))
    }

    @Test
    fun parseCodeAtHttpSchemesNormalizesToWebSocketSchemes() {
        assertEquals(ParsedInvite("wss://example.com/ws", "ABCD"), ListenInvite.parse("abcd@https://example.com"))
        assertEquals(ParsedInvite("wss://Example.com/ws", "ABCD"), ListenInvite.parse("abcd@HTTPS://Example.com"))
        assertEquals(ParsedInvite("ws://example.com/ws", "ABCD"), ListenInvite.parse("abcd@http://example.com"))
        assertEquals(ParsedInvite("wss://example.com/custom", "ABCD"), ListenInvite.parse("abcd@https://example.com/custom"))
    }

    @Test
    fun parseCodeAtInvalidHostReturnsNull() {
        assertNull(ListenInvite.parse("abcd@"))
        assertNull(ListenInvite.parse("@example.com"))
        assertNull(ListenInvite.parse("abcd@   "))
        assertNull(ListenInvite.parse("abcd@wss://"))
        assertNull(ListenInvite.parse("abcd@exa mple.com"))
        assertNull(ListenInvite.parse("abcd@ftp://example.com"))
        assertNull(ListenInvite.parse("abcd@wss:///ws"))
    }

    @Test
    fun parseBlankReturnsNull() {
        assertNull(ListenInvite.parse(""))
        assertNull(ListenInvite.parse("   "))
    }

    // ---------------------------------------------------------------------
    // parse: links
    // ---------------------------------------------------------------------

    @Test
    fun parseHttpsInviteLinks() {
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("https://sivmusic.app/listen/#ABCD"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("  https://sivmusic.app/listen/#abcd  "))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("https://sivmusic.app/listen#abcd"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("HTTPS://SIVMUSIC.APP/listen/#abcd"))
    }

    @Test
    fun parseCustomSchemeInviteLinks() {
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("sivmusic://listen/ABCD"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("sivmusic://listen/abcd/"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("SIVMUSIC://LISTEN/abcd"))
    }

    @Test
    fun parseLinkPayloadWithServerCode() {
        assertEquals(
            ParsedInvite("wss://example.com/ws", "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD@example.com"),
        )
        assertEquals(
            ParsedInvite("wss://example.com:8443/ws", "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD%40example.com%3A8443"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/custom", "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD%40example.com%2Fcustom"),
        )
    }

    @Test
    fun parseLinkRejectsMalformedOrForgedLinks() {
        assertNull(ListenInvite.parse("https://evil.app/listen/#ABCD"))
        assertNull(ListenInvite.parse("sivmusic://other/ABCD"))
        assertNull(ListenInvite.parse("https://sivmusic.app/listen/"))
        assertNull(ListenInvite.parse("https://sivmusic.app/listen/#"))
        assertNull(ListenInvite.parse("sivmusic://listen/"))
        assertNull(ListenInvite.parse("https://sivmusic.app/listen/#%ZZ"))
        assertNull(ListenInvite.parse("https://sivmusic.app/listen/#wss%3A%2F%2Fevil.example"))
        assertNull(ListenInvite.parse("https://sivmusic.app/listen/#ftp%3A%2F%2Fevil.example"))
    }

    // ---------------------------------------------------------------------
    // isDefaultServer / makeInvite / makeLink
    // ---------------------------------------------------------------------

    @Test
    fun isDefaultServerMatchesBlankAndDefaultOnly() {
        assertTrue(ListenInvite.isDefaultServer(""))
        assertTrue(ListenInvite.isDefaultServer("   "))
        assertTrue(ListenInvite.isDefaultServer(ListenInvite.DEFAULT_SERVER))
        assertTrue(ListenInvite.isDefaultServer("WSS://SYNC.SIVMUSIC.APP/ws"))
        assertTrue(ListenInvite.isDefaultServer("https://sync.sivmusic.app/ws"))
        assertFalse(ListenInvite.isDefaultServer("wss://example.com/ws"))
        assertFalse(ListenInvite.isDefaultServer("wss://sync.sivmusic.app/other"))
        assertFalse(ListenInvite.isDefaultServer("not a url"))
    }

    @Test
    fun makeInviteDefaultServerUsesBareCode() {
        assertEquals("AB12", ListenInvite.makeInvite("", " ab12 "))
        assertEquals("AB12", ListenInvite.makeInvite(ListenInvite.DEFAULT_SERVER, "ab12"))
        assertEquals("AB12", ListenInvite.makeInvite("https://sync.sivmusic.app/ws", "ab12"))
        assertEquals("", ListenInvite.makeInvite(ListenInvite.DEFAULT_SERVER, "   "))
    }

    @Test
    fun makeInviteCustomServerStripsWsPathAndNormalizes() {
        assertEquals("AB12@example.com", ListenInvite.makeInvite("wss://example.com/ws", " ab12 "))
        assertEquals("AB12@example.com", ListenInvite.makeInvite("https://example.com/ws", "ab12"))
        assertEquals("AB12@example.com:8443", ListenInvite.makeInvite("wss://example.com:8443/ws", "ab12"))
        assertEquals("AB12@example.com/custom", ListenInvite.makeInvite("wss://example.com/custom", "ab12"))
        assertEquals("AB12", ListenInvite.makeInvite("ftp://example.com/ws", "ab12"))
    }

    @Test
    fun makeLinkEncodesPayloadAndRoundTrips() {
        val defaultLink = ListenInvite.makeLink(ListenInvite.DEFAULT_SERVER, "ab12")
        assertEquals("https://sivmusic.app/listen/#AB12", defaultLink)
        assertEquals(ParsedInvite(null, "AB12"), ListenInvite.parse(defaultLink))

        val customLink = ListenInvite.makeLink("wss://example.com/ws", "ab12")
        assertEquals("https://sivmusic.app/listen/#AB12@example.com", customLink)
        assertEquals(ParsedInvite("wss://example.com/ws", "AB12"), ListenInvite.parse(customLink))

        val portLink = ListenInvite.makeLink("wss://example.com:8443/ws", "ab12")
        assertEquals("https://sivmusic.app/listen/#AB12@example.com:8443", portLink)
        assertEquals(ParsedInvite("wss://example.com:8443/ws", "AB12"), ListenInvite.parse(portLink))

        val pathLink = ListenInvite.makeLink("wss://example.com/custom", "ab12")
        assertEquals(ParsedInvite("wss://example.com/custom", "AB12"), ListenInvite.parse(pathLink))
    }

    @Test
    fun makeLinkEmptyCodeReturnsEmpty() {
        assertEquals("", ListenInvite.makeLink(ListenInvite.DEFAULT_SERVER, ""))
        assertEquals("", ListenInvite.makeLink("wss://example.com/ws", "   "))
    }

    @Test
    fun okHttpAcceptsNormalizedWebSocketSchemes() {
        assertNotNull(Request.Builder().url("wss://example.com/ws").build().url)
        assertNotNull(Request.Builder().url("ws://localhost:8080/ws").build().url)
        assertNotNull(Request.Builder().url("WSS://Host/ws").build().url)
    }

    @Test
    fun connectWithOutOfRangePortReportsErrorInsteadOfThrowing() {
        val client = ListenTogetherClient(OkHttpClient())
        try {
            client.connect("wss://example.com:99999/ws")
            assertEquals(LiveConnection.DISCONNECTED, client.connection.value)
            assertNull(client.room.value)
            assertNotNull(client.error.value)
        } finally {
            client.dispose()
        }
    }

    @Test
    fun inviteRoundTripsThroughParse() {
        val server = "wss://listen.example.com:8443/ws"
        val invite = ListenInvite.makeInvite(server, "q7x2")
        assertEquals("Q7X2@listen.example.com:8443", invite)
        assertEquals(ParsedInvite(server, "Q7X2"), ListenInvite.parse(invite))

        val link = ListenInvite.makeLink(server, "q7x2")
        assertEquals(ParsedInvite(server, "Q7X2"), ListenInvite.parse(link))
    }
}
