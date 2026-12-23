package com.anychat.app.nativeui.data

import org.junit.Assert.*
import org.junit.Test

class ModelAttachmentCapabilityTest {
    @Test fun declaredTextOnlyModelCanStillReceiveTextFiles() {
        val config = ProviderConfig(name = "Fixture", baseUrl = "https://example.invalid/v1", model = "text-only", inputModalities = "text")
        val file = StoredAttachment(name = "file.txt", mime = "text/plain", size = 10, path = "", kind = "text")
        assertTrue(AttachmentStore.supportsPayload(file, config))
        val image = file.copy(name = "image.png", mime = "image/png", kind = "image")
        assertFalse(AttachmentStore.supportsPayload(image, config))
        assertTrue(AttachmentStore.supportsPayload(image, config.copy(inputModalities = null)))
        assertTrue(AttachmentStore.supportsPayload(image, config.copy(inputModalities = "text,image")))
    }
}
