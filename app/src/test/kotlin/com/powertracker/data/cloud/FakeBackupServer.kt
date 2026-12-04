package com.powertracker.data.cloud

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The cloud backup server (web/api/_lib/backupServer.ts), ported rule by rule onto a local HTTP server in memory, so
 * the Android client is tested against the answers the real one gives. [api] reaches it through [CloudApi]'s `open`
 * seam, which is also where [up] = false stands in for no network.
 */
class FakeBackupServer : AutoCloseable {
    data class Call(val op: String, val device: String?, val id: String?, val copy: String?)

    /** A canned answer: status, content type and body. */
    data class Answer(val status: Int, val contentType: String?, val body: ByteArray)

    private class Copy(val day: String, val savedAt: Long, val size: Long)
    private class Manifest(val keyHash: String, var device: String, var copies: List<Copy>, var uploads: List<Long>)

    @Volatile var now: Long = 0
    @Volatile var up: Boolean = true
    /** While set, each request waits for it before it is answered. */
    @Volatile var hold: CountDownLatch? = null
    /** Answers instead of the server when it gives an answer. */
    @Volatile var answer: ((op: String) -> Answer?)? = null

    val calls: MutableList<Call> = CopyOnWriteArrayList()
    fun ops(): List<String> = calls.map { it.op }
    fun uploads(): List<Call> = calls.filter { it.op == "upload" }

    private val manifests = ConcurrentHashMap<String, Manifest>()
    private val blobs = ConcurrentHashMap<String, ByteArray>()
    private val newIds = ConcurrentHashMap<String, Int>()
    private val lock = Any()
    private val threads = Executors.newCachedThreadPool { Thread(it, "fake-backup-server").apply { isDaemon = true } }
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/api/backup/") { exchange -> handle(exchange) }
        start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

    /** A client of this server; with [up] false, opening a connection fails as with no network. */
    fun api(): CloudApi = CloudApi(baseUrl) { url: URL ->
        if (!up) throw IOException("No network")
        url.openConnection() as HttpURLConnection
    }

    /** Waits until [n] requests have arrived. */
    fun awaitCalls(n: Int) {
        val deadline = System.currentTimeMillis() + 10_000
        while (calls.size < n) {
            check(System.currentTimeMillis() < deadline) { "only ${calls.size} of $n requests arrived" }
            Thread.sleep(5)
        }
    }

    override fun close() {
        hold?.countDown()
        server.stop(0)
        threads.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val op = exchange.requestURI.path.removePrefix("/api/backup/")
            val h = exchange.requestHeaders
            val body = exchange.requestBody.readBytes()
            calls += Call(op, h.getFirst("X-Grit-Device"), h.getFirst("X-Grit-Id"), h.getFirst("X-Grit-Copy"))
            hold?.await(10, TimeUnit.SECONDS)
            val canned = answer?.invoke(op)
            val (status, type, bytes) = canned ?: synchronized(lock) { respond(op, exchange, body) }
            if (type != null) exchange.responseHeaders.set("Content-Type", type)
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
        } finally {
            exchange.close()
        }
    }

    private fun json(status: Int, text: String) = Answer(status, "application/json", text.toByteArray())
    private fun error(status: Int, code: String) = json(status, """{"error":"$code"}""")
    private fun notFound() = error(404, "NOT_FOUND")

    private fun respond(op: String, exchange: HttpExchange, body: ByteArray): Answer {
        if (op !in setOf("upload", "list", "download", "takeover", "delete")) return Answer(404, "text/plain", "no such op".toByteArray())
        val h = exchange.requestHeaders
        if (exchange.requestMethod != "POST") return error(405, "METHOD")
        if (h.getFirst("X-Grit-Api") != "1") return error(426, "UPDATE_GRIT")
        val id = h.getFirst("X-Grit-Id") ?: ""
        val key = h.getFirst("X-Grit-Key") ?: ""
        val device = h.getFirst("X-Grit-Device")
        val copyDay = h.getFirst("X-Grit-Copy")
        val needsDevice = op == "upload" || op == "takeover" || op == "delete"
        if (!ID.matches(id) || !isWriteKey(key) ||
            (needsDevice && (device == null || !DEVICE.matches(device))) ||
            (op == "download" && copyDay != null && !DAY.matches(copyDay))
        ) {
            return error(400, "BAD_REQUEST")
        }
        if (op == "upload") {
            if (body.size > MAX_BODY) return error(413, "TOO_LARGE")
            if (body.size < 32 || !body.copyOfRange(0, 4).contentEquals("GRT1".toByteArray())) return error(400, "BAD_REQUEST")
        }
        val keyHash = sha256Hex(key)
        val manifest = manifests[id]
        if (manifest == null) {
            if (op != "upload" || device == null) return notFound()
            val day = utcDay(now)
            val count = newIds[day] ?: 0
            if (count >= 50) return error(429, "RATE_LIMITED")
            val created = Manifest(keyHash, device, emptyList(), emptyList())
            val answer = upload(id, created, device, body)
            if (answer.status == 200) manifests[id] = created
            newIds[day] = count + 1
            return answer
        }
        if (manifest.keyHash != keyHash) return notFound()
        return when (op) {
            "upload" -> upload(id, manifest, device!!, body)
            "list" -> json(200, """{"copies":[${manifest.copies.joinToString(",") { """{"day":"${it.day}","savedAt":${it.savedAt},"size":${it.size}}""" }}]}""")
            "download" -> {
                val copy = if (copyDay == null) manifest.copies.firstOrNull() else manifest.copies.firstOrNull { it.day == copyDay }
                val bytes = copy?.let { blobs["$id/${it.day}"] } ?: return notFound()
                Answer(200, "application/octet-stream", bytes)
            }
            "takeover" -> {
                manifest.device = device!!
                json(200, "{}")
            }
            else -> { // delete
                // Only the phone that uploads under the code deletes it.
                if (manifest.device != device) return error(409, "TAKEN_OVER")
                manifests.remove(id)
                blobs.keys.removeIf { it.startsWith("$id/") }
                json(200, "{}")
            }
        }
    }

    private fun upload(id: String, manifest: Manifest, device: String, body: ByteArray): Answer {
        if (manifest.device != device) return error(409, "TAKEN_OVER")
        val uploads = manifest.uploads.filter { it > now - HOUR && it <= now }
        if (uploads.size >= 12) return error(429, "RATE_LIMITED")
        val day = utcDay(now)
        val copies = (listOf(Copy(day, now, body.size.toLong())) + manifest.copies.filter { it.day != day }).sortedByDescending { it.day }
        blobs["$id/$day"] = body
        manifest.copies = copies.take(10)
        manifest.uploads = uploads + now
        copies.drop(10).forEach { blobs.remove("$id/${it.day}") }
        return json(200, """{"savedAt":$now}""")
    }

    companion object {
        private const val MAX_BODY = 2 * 1024 * 1024
        private const val HOUR = 3_600_000L
        private val ID = Regex("^[0-9a-f]{64}$")
        private val KEY = Regex("^[A-Za-z0-9_-]{43}$")
        private val DEVICE = Regex("^[A-Za-z0-9-]{1,64}$")
        private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun utcDay(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()

        private fun isWriteKey(key: String): Boolean {
            if (!KEY.matches(key)) return false
            val decoded = runCatching { Base64.getUrlDecoder().decode(key) }.getOrNull() ?: return false
            return decoded.size == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) == key
        }

        private fun sha256Hex(text: String) =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
