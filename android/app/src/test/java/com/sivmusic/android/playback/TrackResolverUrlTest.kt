package com.sivmusic.android.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackResolverUrlTest {
    @Test
    fun acceptsHttpAndHttps() {
        assertTrue(TrackResolver.isHttpUrl("https://rr1.googlevideo.com/videoplayback?id=1"))
        assertTrue(TrackResolver.isHttpUrl("http://rr1.googlevideo.com/videoplayback"))
        assertTrue(TrackResolver.isHttpUrl("HTTPS://RR1.GOOGLEVIDEO.COM/videoplayback"))
    }

    @Test
    fun rejectsOtherSchemesAndSchemelessInput() {
        assertFalse(TrackResolver.isHttpUrl("file:///data/data/com.sivmusic.android/files/x"))
        assertFalse(TrackResolver.isHttpUrl("content://media/external/audio/media/1"))
        assertFalse(TrackResolver.isHttpUrl("javascript:alert(1)"))
        assertFalse(TrackResolver.isHttpUrl("ftp://host/file"))
        assertFalse(TrackResolver.isHttpUrl("//host/no-scheme"))
        assertFalse(TrackResolver.isHttpUrl(""))
    }
}
