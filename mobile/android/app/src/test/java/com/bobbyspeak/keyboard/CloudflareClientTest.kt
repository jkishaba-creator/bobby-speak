package com.bobbyspeak.keyboard

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL

class CloudflareClientTest {

    @Test
    fun `transcribe normalizes credentials and extracts transcript`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"text":"hello world"},"errors":[],"messages":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.transcribe(
            CloudflareCredentials.fromRaw(" account-id ", "Bearer cfut\\_example"),
            "base64-audio"
        )

        assertEquals(CloudflareResult.Success("hello world"), result)
        assertEquals("cfut_example", transport.lastBearerToken)
        assertTrue(transport.lastUrl.toString().endsWith("/accounts/account-id/ai/run/@cf/openai/whisper-large-v3-turbo"))
        assertEquals("base64-audio", transport.lastBody.getString("audio"))
        assertEquals("transcribe", transport.lastBody.getString("task"))
    }

    @Test
    fun `verify exercises the configured account against the production text model`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"OK"},"errors":[],"messages":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.verify(CloudflareCredentials.fromRaw("account-id", "token"))

        assertEquals(CloudflareResult.Success(Unit), result)
        assertTrue(transport.lastUrl.toString().endsWith("/accounts/account-id/ai/run/@cf/meta/llama-3.3-70b-instruct-fp8-fast"))
        assertEquals(1, transport.lastBody.getInt("max_tokens"))
        assertEquals("user", transport.lastBody.getJSONArray("messages").getJSONObject(0).getString("role"))
    }

    @Test
    fun `Cloudflare error envelope is returned instead of becoming empty speech`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                403,
                """{"success":false,"result":null,"errors":[{"message":"Workers AI access denied"}],"messages":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.transcribe(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "base64-audio"
        )

        assertTrue(result is CloudflareResult.Failure)
        result as CloudflareResult.Failure
        assertEquals(403, result.statusCode)
        assertEquals(CloudflareFailureKind.AUTHORIZATION, result.kind)
        assertEquals("Workers AI access denied", result.message)
    }

    @Test
    fun `plain dictation sends the extension's verbatim grammar prompt`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"Hello, world."},"errors":[],"messages":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.runAction(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "hello world",
            BobbyActionCatalog.dictation,
            ImeTone.NONE
        )

        assertEquals(CloudflareResult.Success("Hello, world."), result)
        val systemPrompt = transport.lastBody
            .getJSONArray("messages")
            .getJSONObject(0)
            .getString("content")
        // Issue #6 requires this to match src/processing/stages/grammar.ts
        // character for character, so the keyboard and the desktop extension
        // return the same text for the same words.
        assertEquals(
            "You correct dictated text. Fix grammar, punctuation, capitalization, and " +
                "sentence boundaries so it reads like clean writing. Keep the wording and " +
                "meaning \u2014 do not add, remove, answer, or comment on the content. Reply " +
                "with ONLY the corrected text, no preamble or quotes.",
            systemPrompt
        )
        assertEquals(0.2, transport.lastBody.getDouble("temperature"), 0.0001)
    }

    @Test
    fun `run action appends tone only to toneable actions`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"Done"},"errors":[],"messages":[]}"""
            )
        )
        val client = CloudflareClient(transport)
        val credentials = CloudflareCredentials.fromRaw("account-id", "token")

        client.runAction(
            credentials,
            "hello",
            BobbyActionCatalog.sharpen,
            ImeTone.CONFIDENT
        )
        val sharpenPrompt = transport.lastBody
            .getJSONArray("messages")
            .getJSONObject(0)
            .getString("content")
        assertTrue(sharpenPrompt.contains("confident tone"))

        client.runAction(
            credentials,
            "hello",
            BobbyActionCatalog.summarize,
            ImeTone.CONFIDENT
        )
        val summaryPrompt = transport.lastBody
            .getJSONArray("messages")
            .getJSONObject(0)
            .getString("content")
        assertTrue(!summaryPrompt.contains("confident tone"))
    }


    // ---------------------------------------------------------------- failures
    //
    // Every kind maps to a different message in the keyboard, and a
    // misclassified failure sends the user to the wrong fix — "check your
    // internet" when the real problem is an expired token.

    @Test
    fun `a 401 is reported as an authorization problem`() {
        val result = failingTranscribe(
            401,
            """{"success":false,"errors":[{"message":"Invalid API token"}],"result":null}"""
        )

        assertEquals(CloudflareFailureKind.AUTHORIZATION, result.kind)
        assertEquals("Invalid API token", result.message)
    }

    @Test
    fun `a 404 points at setup rather than the network`() {
        val result = failingTranscribe(404, """{"success":false,"errors":[]}""")

        assertEquals(CloudflareFailureKind.NOT_FOUND, result.kind)
    }

    @Test
    fun `a 429 is reported as rate limiting`() {
        val result = failingTranscribe(429, """{"success":false,"errors":[]}""")

        assertEquals(CloudflareFailureKind.RATE_LIMITED, result.kind)
    }

    @Test
    fun `a 500 is reported as a provider failure`() {
        val result = failingTranscribe(500, """{"success":false,"errors":[]}""")

        assertEquals(CloudflareFailureKind.PROVIDER, result.kind)
    }

    @Test
    fun `a socket timeout is reported as a timeout`() {
        val result = throwingTranscribe(SocketTimeoutException("timed out"))

        assertEquals(CloudflareFailureKind.TIMEOUT, result.kind)
    }

    @Test
    fun `a dropped connection is reported as a network failure`() {
        val result = throwingTranscribe(IOException("unreachable"))

        assertEquals(CloudflareFailureKind.NETWORK, result.kind)
    }

    @Test
    fun `a non-JSON body is reported as malformed rather than crashing`() {
        val result = failingTranscribe(200, "<html>gateway</html>")

        assertEquals(CloudflareFailureKind.MALFORMED_RESPONSE, result.kind)
    }

    @Test
    fun `success false with a 200 is still a failure`() {
        val result = failingTranscribe(
            200,
            """{"success":false,"errors":[{"message":"Model overloaded"}]}"""
        )

        assertEquals("Model overloaded", result.message)
    }

    @Test
    fun `silence is reported instead of committing empty text`() {
        val result = failingTranscribe(
            200,
            """{"success":true,"result":{"text":"   "},"errors":[]}"""
        )

        // A well-formed response that simply found no speech — the request
        // worked, so this is a provider outcome rather than a broken payload.
        assertEquals(CloudflareFailureKind.PROVIDER, result.kind)
        assertEquals("Cloudflare recognized no speech", result.message)
    }

    @Test
    fun `missing credentials fail before any request is made`() {
        val transport = FakeTransport(CloudflareHttpResponse(200, "{}"))
        val client = CloudflareClient(transport)

        val result = client.transcribe(CloudflareCredentials.fromRaw("", ""), "audio")

        assertEquals(
            CloudflareFailureKind.CREDENTIALS,
            (result as CloudflareResult.Failure).kind
        )
        assertFalse(transport.wasCalled)
    }

    // ------------------------------------------------------------ transforms

    @Test
    fun `wrapping quotes are stripped from model output`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"\"Hello, world.\""},"errors":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.runAction(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "hello world",
            BobbyActionCatalog.dictation,
            ImeTone.NONE
        )

        assertEquals(CloudflareResult.Success("Hello, world."), result)
    }

    @Test
    fun `a rambling dictation result falls back to what the user said`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"${"padding ".repeat(60)}"},"errors":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.runAction(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "hello world",
            BobbyActionCatalog.dictation,
            ImeTone.NONE
        )

        // Better to insert the raw transcript than paragraphs of invention.
        assertEquals(CloudflareResult.Success("hello world"), result)
    }

    @Test
    fun `summarize is allowed to come back much shorter`() {
        val transport = FakeTransport(
            CloudflareHttpResponse(
                200,
                """{"success":true,"result":{"response":"Short."},"errors":[]}"""
            )
        )
        val client = CloudflareClient(transport)

        val result = client.runAction(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "a much longer piece of dictated text that should be condensed down",
            BobbyActionCatalog.summarize,
            ImeTone.NONE
        )

        // The dictation length guard must not apply here — shortening is the
        // entire point of Summarize.
        assertEquals(CloudflareResult.Success("Short."), result)
    }

    private fun failingTranscribe(status: Int, body: String): CloudflareResult.Failure {
        val client = CloudflareClient(FakeTransport(CloudflareHttpResponse(status, body)))
        val result = client.transcribe(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "base64-audio"
        )
        return result as CloudflareResult.Failure
    }

    private fun throwingTranscribe(error: Exception): CloudflareResult.Failure {
        val client = CloudflareClient(ThrowingTransport(error))
        val result = client.transcribe(
            CloudflareCredentials.fromRaw("account-id", "token"),
            "base64-audio"
        )
        return result as CloudflareResult.Failure
    }

    private class ThrowingTransport(private val error: Exception) : CloudflareTransport {
        override fun post(url: URL, bearerToken: String, body: JSONObject): CloudflareHttpResponse =
            throw error
    }

    private class FakeTransport(
        private val response: CloudflareHttpResponse
    ) : CloudflareTransport {
        lateinit var lastUrl: URL
        lateinit var lastBearerToken: String
        lateinit var lastBody: JSONObject
        var wasCalled = false

        override fun post(url: URL, bearerToken: String, body: JSONObject): CloudflareHttpResponse {
            wasCalled = true
            lastUrl = url
            lastBearerToken = bearerToken
            lastBody = body
            return response
        }
    }
}
