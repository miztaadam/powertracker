package com.powertracker.data.cloud

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cloud backup's requests and how their answers map (web `api.test.ts`), against a local server. */
class CloudApiTest {
    private val keys = CloudCrypto.deriveKeys("0123456789ABCDEFGHJKMNPQR")
    private val device = "8f0c2a5e-1b2d-4c3e-9f4a-5b6c7d8e9f00"
    private val envelope = byteArrayOf(0x47, 0x52, 0x54, 0x31) + ByteArray(28) { 7 }
    private val server = FakeBackupServer()

    /** What the server saw of each request: path, method and headers. */
    private class Seen(val path: String, val method: String, val headers: Map<String, String>, val body: ByteArray)

    private val seen = mutableListOf<Seen>()
    private var answer: (op: String) -> FakeBackupServer.Answer = { json(200, "{}") }

    /** A server that records each request and gives [answer]. */
    private val recording = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            try {
                val headers = exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.first() }
                seen += Seen(exchange.requestURI.toString(), exchange.requestMethod, headers, exchange.requestBody.readBytes())
                val a = answer(exchange.requestURI.path.substringAfterLast('/'))
                if (a.contentType != null) exchange.responseHeaders.set("Content-Type", a.contentType)
                exchange.sendResponseHeaders(a.status, if (a.body.isEmpty()) -1 else a.body.size.toLong())
                if (a.body.isNotEmpty()) exchange.responseBody.write(a.body)
            } finally {
                exchange.close()
            }
        }
        start()
    }
    private val api = CloudApi("http://127.0.0.1:${recording.address.port}")

    @After
    fun tearDown() {
        recording.stop(0)
        server.close()
    }

    private fun call(f: suspend () -> CloudResult<Any?>) = f

    private fun json(status: Int, text: String) = FakeBackupServer.Answer(status, "application/json", text.toByteArray())

    /** Every operation, each with the body of its OK answer. */
    private val ops: List<Triple<String, suspend () -> CloudResult<Any?>, () -> FakeBackupServer.Answer>> = listOf(
        Triple("upload", { api.upload(keys, device, envelope) }, { json(200, """{"savedAt":5}""") }),
        Triple("list", { api.list(keys) }, { json(200, """{"copies":[{"day":"2026-12-01","savedAt":5,"size":32}]}""") }),
        Triple("download", { api.download(keys, null) }, { FakeBackupServer.Answer(200, "application/octet-stream", envelope) }),
        Triple("takeover", { api.takeOver(keys, device) }, { json(200, "{}") }),
        Triple("delete", { api.deleteAll(keys, device) }, { json(200, "{}") }),
    )

    @Test
    fun apiSendsHeadersNotUrl() = runBlocking {
        answer = { json(200, """{"savedAt":1793000000000}""") }
        assertEquals(CloudResult.Ok(SavedCopy(1_793_000_000_000)), api.upload(keys, device, envelope))
        val upload = seen.single()
        assertEquals("/api/backup/upload", upload.path)
        assertEquals("POST", upload.method)
        assertEquals("1", upload.headers["x-grit-api"])
        assertEquals(keys.backupId, upload.headers["x-grit-id"])
        assertEquals(keys.writeKey, upload.headers["x-grit-key"])
        assertEquals(device, upload.headers["x-grit-device"])
        assertEquals("application/octet-stream", upload.headers["content-type"])
        assertArrayEquals(envelope, upload.body)

        // Every other operation: the URL names only the operation; the id, the key and the copy's day are headers.
        seen.clear()
        answer = { op -> ops.first { it.first == op }.third() }
        assertTrue(api.list(keys) is CloudResult.Ok)
        assertTrue(api.download(keys, "2026-11-30") is CloudResult.Ok)
        assertTrue(api.download(keys, null) is CloudResult.Ok)
        assertTrue(api.takeOver(keys, device) is CloudResult.Ok)
        assertTrue(api.deleteAll(keys, device) is CloudResult.Ok)
        assertEquals(
            listOf("/api/backup/list", "/api/backup/download", "/api/backup/download", "/api/backup/takeover", "/api/backup/delete"),
            seen.map { it.path },
        )
        for (s in seen) {
            assertFalse(s.path.contains(keys.backupId))
            assertFalse(s.path.contains(keys.writeKey))
            assertEquals("POST", s.method)
            assertEquals("1", s.headers["x-grit-api"])
            assertEquals(keys.backupId, s.headers["x-grit-id"])
            assertEquals(keys.writeKey, s.headers["x-grit-key"])
        }
        assertEquals("2026-11-30", seen[1].headers["x-grit-copy"])
        assertNull(seen[2].headers["x-grit-copy"])
        // Delete names the device too: only the phone that holds the backup may delete it.
        assertEquals(device, seen[4].headers["x-grit-device"])
        assertEquals(device, seen[3].headers["x-grit-device"])
    }

    @Test
    fun apiMapsStatuses() = runBlocking {
        val rows = listOf(
            Triple(404, """{"error":"NOT_FOUND"}""", CloudError.NOT_FOUND),
            Triple(409, """{"error":"TAKEN_OVER"}""", CloudError.TAKEN_OVER),
            Triple(426, """{"error":"UPDATE_GRIT"}""", CloudError.UPDATE_GRIT),
            Triple(413, """{"error":"TOO_LARGE"}""", CloudError.TOO_LARGE),
            Triple(429, """{"error":"RATE_LIMITED"}""", CloudError.RATE_LIMITED),
            Triple(400, """{"error":"BAD_REQUEST"}""", CloudError.UNREACHABLE),
            Triple(500, """{"error":"SERVER_ERROR"}""", CloudError.UNREACHABLE),
            Triple(503, "\"busy\"", CloudError.UNREACHABLE),
            Triple(201, "{}", CloudError.UNREACHABLE),
        )
        for ((name, run, ok) in ops) {
            for ((status, body, error) in rows) {
                answer = { json(status, body) }
                assertEquals("$name $status", CloudResult.Failed(error), run())
            }
            // A 404 or a 409 is acted on only when it is the API's own answer, its JSON naming that error: any other (a
            // host with no backup function, a proxy's page) is as good as no answer.
            val notOurs = listOf(
                FakeBackupServer.Answer(404, "text/plain", "gone".toByteArray()),
                FakeBackupServer.Answer(404, null, ByteArray(0)),
                FakeBackupServer.Answer(404, "text/html", "<!doctype html><html></html>".toByteArray()),
                FakeBackupServer.Answer(404, "text/plain", """{"error":"NOT_FOUND"}""".toByteArray()),
                json(404, """{"error":"TAKEN_OVER"}"""),
                json(404, "{}"),
                json(404, "{not json"),
                FakeBackupServer.Answer(409, "text/plain", "conflict".toByteArray()),
                json(409, """{"error":"NOT_FOUND"}"""),
                json(409, """["TAKEN_OVER"]"""),
            )
            for (a in notOurs) {
                answer = { a }
                assertEquals("$name ${a.status} ${String(a.body)}", CloudResult.Failed(CloudError.UNREACHABLE), run())
            }
            answer = { ok() }
            assertTrue("$name OK", run() is CloudResult.Ok)
        }

        // A 200 whose JSON is not the expected shape is UNREACHABLE.
        val wrong: List<Pair<suspend () -> CloudResult<Any?>, String>> = listOf(
            call { api.upload(keys, device, envelope) } to "{}",
            call { api.upload(keys, device, envelope) } to """{"savedAt":"5"}""",
            call { api.upload(keys, device, envelope) } to """{"savedAt":-1}""",
            call { api.upload(keys, device, envelope) } to "null",
            call { api.list(keys) } to "{}",
            call { api.list(keys) } to """{"copies":{}}""",
            call { api.list(keys) } to """{"copies":[{"day":"2026-12-01","savedAt":5}]}""",
            call { api.list(keys) } to """{"copies":[{"day":20261201,"savedAt":5,"size":32}]}""",
            call { api.list(keys) } to """{"copies":[{"day":"today","savedAt":5,"size":32}]}""",
            call { api.list(keys) } to "{not json",
            call { api.takeOver(keys, device) } to "[]",
            call { api.takeOver(keys, device) } to "null",
            call { api.deleteAll(keys, device) } to "\"ok\"",
        )
        for ((run, body) in wrong) {
            answer = { json(200, body) }
            assertEquals(body, CloudResult.Failed(CloudError.UNREACHABLE), run())
        }

        answer = { json(200, """{"copies":[{"day":"2026-12-01","savedAt":5,"size":32},{"day":"2026-11-30","savedAt":4,"size":33}]}""") }
        assertEquals(CloudResult.Ok(listOf(CopyInfo("2026-12-01", 5, 32), CopyInfo("2026-11-30", 4, 33))), api.list(keys))
        answer = { FakeBackupServer.Answer(200, "application/octet-stream", envelope) }
        assertArrayEquals(envelope, (api.download(keys, null) as CloudResult.Ok).value)
    }

    @Test
    fun apiHtmlAnswerIsUnreachable() = runBlocking {
        // The vite preview server answers an unknown path with index.html and 200.
        val html = "<!doctype html><html><head><title>Grit</title></head><body></body></html>".toByteArray()
        for ((name, run, _) in ops) {
            answer = { FakeBackupServer.Answer(200, "text/html; charset=utf-8", html) }
            assertEquals(name, CloudResult.Failed(CloudError.UNREACHABLE), run())
        }
        // JSON-shaped text not labelled as JSON is not trusted either.
        answer = { FakeBackupServer.Answer(200, "text/plain", """{"savedAt":5}""".toByteArray()) }
        assertEquals(CloudResult.Failed(CloudError.UNREACHABLE), api.upload(keys, device, envelope))
        // A download answered with JSON is an error page, not a copy.
        answer = { json(200, "{}") }
        assertEquals(CloudResult.Failed(CloudError.UNREACHABLE), api.download(keys, null))
    }

    @Test
    fun apiFetchThrowsIsUnreachable() = runBlocking {
        val opened = mutableListOf<HttpURLConnection>()
        val failing = CloudApi("http://127.0.0.1:${recording.address.port}") { throw IOException("No network") }
        val timingOut = CloudApi("http://127.0.0.1:${recording.address.port}") { url: URL ->
            (url.openConnection() as HttpURLConnection).also { opened += it }
        }
        for (run in listOf<suspend (CloudApi) -> CloudResult<Any?>>(
            { it.upload(keys, device, envelope) },
            { it.list(keys) },
            { it.download(keys, null) },
            { it.takeOver(keys, device) },
            { it.deleteAll(keys, device) },
        )) {
            assertEquals(CloudResult.Failed(CloudError.UNREACHABLE), run(failing))
            // A request that hangs is given up after 20 seconds, and a redirect is never followed (it would carry the
            // id and the key to another address).
            answer = { json(200, "{}") }
            run(timingOut)
            val connection = opened.last()
            assertEquals(20_000, connection.connectTimeout)
            assertEquals(20_000, connection.readTimeout)
            assertFalse(connection.instanceFollowRedirects)
        }
        assertEquals(5, opened.size)

        // A redirect is an answer that is not 200.
        answer = { FakeBackupServer.Answer(302, "text/plain", ByteArray(0)) }
        assertEquals(CloudResult.Failed(CloudError.UNREACHABLE), api.list(keys))

        // The real server's answers, through the real client.
        val real = server.api()
        assertEquals(CloudResult.Failed(CloudError.NOT_FOUND), real.list(keys))
        assertTrue(real.upload(keys, device, envelope) is CloudResult.Ok)
        server.up = false
        assertEquals(CloudResult.Failed(CloudError.UNREACHABLE), real.list(keys))
    }
}
