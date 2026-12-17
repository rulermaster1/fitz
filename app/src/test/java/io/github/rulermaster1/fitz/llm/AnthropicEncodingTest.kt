package io.github.rulermaster1.fitz.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression for issues #3 and #5: an error tool_result must contain only text. */
class AnthropicEncodingTest {
    private val client = AnthropicClient(OkHttpClient(), "test-key")

    private fun type(o: JsonObject) = o["type"]!!.jsonPrimitive.content

    @Test
    fun errorToolResultWithScreenshotIsTextOnlyAndImageFollows() {
        val req = LlmRequest(
            model = "claude-sonnet-5-5",
            system = "",
            messages = listOf(
                LlmMessage.user("delete the app"),
                LlmMessage(LlmRole.ASSISTANT, listOf(Block.ToolUse("t1", "tap", buildJsonObject {}))),
                LlmMessage(
                    LlmRole.USER,
                    listOf(
                        Block.ToolResult(
                            "t1", "tap",
                            listOf(Block.Text("Nothing changed."), Block.Image("aGVsbG8=", "image/jpeg")),
                            isError = true,
                        ),
                    ),
                ),
            ),
        )
        val body = client.buildBody(req)
        val last = body["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonArray.map { it.jsonObject }

        val result = last.first()
        assertEquals("tool_result", type(result))
        assertEquals(true, result["is_error"]!!.jsonPrimitive.content.toBoolean())
        val inner = result["content"] as JsonArray
        assertTrue("error tool_result must be text-only", inner.all { type(it.jsonObject) == "text" })

        // The screenshot is still sent, after the tool_result.
        assertTrue(last.drop(1).any { type(it) == "image" })
    }

    @Test
    fun successfulToolResultKeepsItsImage() {
        val req = LlmRequest(
            model = "claude-sonnet-5-5",
            system = "",
            messages = listOf(
                LlmMessage.user("look"),
                LlmMessage(LlmRole.ASSISTANT, listOf(Block.ToolUse("t1", "screenshot", buildJsonObject {}))),
                LlmMessage(LlmRole.USER, listOf(Block.ToolResult("t1", "screenshot", listOf(Block.Text("ok"), Block.Image("aGVsbG8="))))),
            ),
        )
        val last = client.buildBody(req)["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonArray
        val inner = last.first().jsonObject["content"] as JsonArray
        assertTrue(inner.any { type(it.jsonObject) == "image" })
    }
}
