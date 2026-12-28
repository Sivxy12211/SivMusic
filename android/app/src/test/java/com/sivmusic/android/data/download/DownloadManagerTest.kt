package com.sivmusic.android.data.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadManagerTest {

    // --- isSafeVideoId: valid ids ---

    @Test
    fun isSafeVideoId_acceptsStandardVideoId() {
        assertTrue(DownloadManager.isSafeVideoId("dQw4w9WgXcQ"))
    }

    @Test
    fun isSafeVideoId_acceptsHyphenAndUnderscore() {
        assertTrue(DownloadManager.isSafeVideoId("a-b_C09"))
    }

    @Test
    fun isSafeVideoId_acceptsSingleCharacter() {
        assertTrue(DownloadManager.isSafeVideoId("v"))
    }

    @Test
    fun isSafeVideoId_acceptsExactly64Characters() {
        assertTrue(DownloadManager.isSafeVideoId("a".repeat(64)))
    }

    @Test
    fun isSafeVideoId_acceptsFullAllowedAlphabet() {
        assertTrue(DownloadManager.isSafeVideoId("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"))
    }

    // --- isSafeVideoId: invalid ids ---

    @Test
    fun isSafeVideoId_rejectsEmpty() {
        assertFalse(DownloadManager.isSafeVideoId(""))
    }

    @Test
    fun isSafeVideoId_rejectsParentTraversal() {
        assertFalse(DownloadManager.isSafeVideoId("../x"))
        assertFalse(DownloadManager.isSafeVideoId(".."))
    }

    @Test
    fun isSafeVideoId_rejectsPathSeparators() {
        assertFalse(DownloadManager.isSafeVideoId("a/b"))
        assertFalse(DownloadManager.isSafeVideoId("a\\b"))
    }

    @Test
    fun isSafeVideoId_rejectsDot() {
        assertFalse(DownloadManager.isSafeVideoId("a.b"))
        assertFalse(DownloadManager.isSafeVideoId("abc."))
    }

    @Test
    fun isSafeVideoId_rejects65Characters() {
        assertFalse(DownloadManager.isSafeVideoId("a".repeat(65)))
    }

    @Test
    fun isSafeVideoId_rejectsWhitespace() {
        assertFalse(DownloadManager.isSafeVideoId("a b"))
        assertFalse(DownloadManager.isSafeVideoId(" dQw4w9WgXcQ"))
        assertFalse(DownloadManager.isSafeVideoId("dQw4w9WgXcQ "))
        assertFalse(DownloadManager.isSafeVideoId("dQw4w9WgXcQ\n"))
        assertFalse(DownloadManager.isSafeVideoId("dQw4\tw9WgXcQ"))
    }

    @Test
    fun isSafeVideoId_rejectsLocalTrackPrefix() {
        assertFalse(DownloadManager.isSafeVideoId("local:abc"))
    }

    @Test
    fun isSafeVideoId_rejectsOtherUnsafeCharacters() {
        assertFalse(DownloadManager.isSafeVideoId("a?b"))
        assertFalse(DownloadManager.isSafeVideoId("a%2fb"))
        assertFalse(DownloadManager.isSafeVideoId("a\u0000b"))
        assertFalse(DownloadManager.isSafeVideoId("ïd"))
        assertFalse(DownloadManager.isSafeVideoId("id\u0000"))
    }
}
