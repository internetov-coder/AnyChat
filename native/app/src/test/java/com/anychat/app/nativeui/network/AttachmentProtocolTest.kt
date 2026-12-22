package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderFormat
import org.junit.Assert.*
import org.junit.Test

class AttachmentProtocolTest {
    private val image = PromptAttachment("photo.png", "image/png", "image", data = "QUJD")
    private val pdf = PromptAttachment("notes.pdf", "application/pdf", "pdf", data = "QUJD")
    private val text = PromptAttachment("sample.py", "text/plain", "text", text = "print(42)")

    @Test fun openAiCombinesTextFilesAndImages() {
        val request = ProviderProtocol.chatRequest(ProviderFormat.OPENAI, "model",
            listOf(PromptMessage("user", "Read", listOf(text, image, pdf))), "", true)
        val parts = request["messages"].asJsonArray[0].asJsonObject["content"].asJsonArray
        assertTrue(parts[0].asJsonObject["text"].asString.contains("print(42)"))
        assertEquals("image_url", parts[1].asJsonObject["type"].asString)
        assertEquals("file", parts[2].asJsonObject["type"].asString)
    }

    @Test fun responsesUsesInputImageAndInputFile() {
        val request = ProviderProtocol.chatRequest(ProviderFormat.RESPONSES, "model",
            listOf(PromptMessage("user", "", listOf(image, pdf))), "", true)
        val parts = request["input"].asJsonArray[0].asJsonObject["content"].asJsonArray
        assertEquals("input_image", parts[0].asJsonObject["type"].asString)
        assertEquals("input_file", parts[1].asJsonObject["type"].asString)
    }

    @Test fun anthropicAndGeminiHaveNativeMediaPaths() {
        val messages = listOf(PromptMessage("user", "Read", listOf(image, pdf)))
        val anthropic = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "model", messages, "", true)
        assertEquals("document", anthropic["messages"].asJsonArray[0].asJsonObject["content"].asJsonArray[2].asJsonObject["type"].asString)
        val gemini = ProviderProtocol.chatRequest(ProviderFormat.GEMINI, "model", messages, "", true)
        assertEquals("image/png", gemini["contents"].asJsonArray[0].asJsonObject["parts"].asJsonArray[1].asJsonObject["inlineData"].asJsonObject["mimeType"].asString)
    }
}
