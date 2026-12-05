package com.nuvio.app.features.player

import androidx.media3.common.MimeTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackContainerMimeTest {
    @Test
    fun normalizeMimeTypeKeepsAviContentTypes() {
        assertEquals(MimeTypes.VIDEO_AVI, normalizeMimeType("video/avi"))
        assertEquals(MimeTypes.VIDEO_AVI, normalizeMimeType("video/x-msvideo"))
        assertEquals(MimeTypes.VIDEO_AVI, normalizeMimeType("video/x-msvideo; charset=binary"))
        assertTrue(isAviContainerMime(normalizeMimeType("video/avi")))
        assertTrue(isAviContainerMime(normalizeMimeType("video/x-msvideo")))
        assertFalse(isAviContainerMime(normalizeMimeType("video/mp4")))
    }
}
