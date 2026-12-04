package com.powertracker.data.cloud

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/*
 * The cloud backup's requests, as web/src/cloud/api.ts makes them: the only network calls in the app. They go only to
 * Grit's own server, `/api/backup/<op>`; the backup id and write key go in headers, never in the URL. The server and
 * its answers are in docs/exec-plans/2026-12-04-cloud-backup.md, "Server API".
 */

enum class CloudError { NOT_FOUND, TAKEN_OVER, UPDATE_GRIT, TOO_LARGE, RATE_LIMITED, UNREACHABLE }

sealed interface CloudResult<out T> {
    data class Ok<out T>(val value: T) : CloudResult<T>
    data class Failed(val error: CloudError) : CloudResult<Nothing>
}

/** One copy on the server: one per UTC [day] (`YYYY-MM-DD`). */
data class CopyInfo(val day: String, val savedAt: Long, val size: Long)

/** An upload's answer: when the server saved the copy. */
data class SavedCopy(val savedAt: Long)

class CloudApi(
    private val baseUrl: String = "https://grit-jet.vercel.app",
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    suspend fun upload(keys: CloudKeys, deviceId: String, envelope: ByteArray): CloudResult<SavedCopy> =
        request("upload", keys, mapOf("X-Grit-Device" to deviceId, "Content-Type" to "application/octet-stream"), envelope) { c ->
            val json = jsonOf(c) as? JsonObject
            json?.get("savedAt")?.let(::countOf)?.let(::SavedCopy)
        }

    /** The copies, newest first. */
    suspend fun list(keys: CloudKeys): CloudResult<List<CopyInfo>> =
        request("list", keys, emptyMap(), null) { c ->
            val copies = ((jsonOf(c) as? JsonObject)?.get("copies") as? JsonArray) ?: return@request null
            copies.map { copyOf(it) ?: return@request null }
        }

    /** The envelope of the copy saved on [day], or of the newest copy when [day] is null. */
    suspend fun download(keys: CloudKeys, day: String?): CloudResult<ByteArray> =
        request("download", keys, if (day == null) emptyMap() else mapOf("X-Grit-Copy" to day), null) { c ->
            val type = contentType(c)
            // An error page (the preview server's index.html) or an error answer is not a copy.
            if (type.startsWith("text/html") || type.startsWith("application/json")) null else c.inputStream.use { it.readBytes() }
        }

    /** Makes this device the one that uploads under these keys. */
    suspend fun takeOver(keys: CloudKeys, deviceId: String): CloudResult<Unit> =
        request("takeover", keys, mapOf("X-Grit-Device" to deviceId), null, ::emptyAnswer)

    /**
     * Deletes the backup and every copy from the server. Only the device that uploads under these keys may: from any
     * other the answer is TAKEN_OVER, and nothing is deleted.
     */
    suspend fun deleteAll(keys: CloudKeys, deviceId: String): CloudResult<Unit> =
        request("delete", keys, mapOf("X-Grit-Device" to deviceId), null, ::emptyAnswer)

    /**
     * Sends one request and reads its answer. [read] turns a 200's answer into the value, or null when it is not the
     * expected answer. Any other status maps by the status, except that a 404 or a 409 counts only when it is the API's
     * own answer (`{"error":"NOT_FOUND"}`, `{"error":"TAKEN_OVER"}`): the app acts on those (a backup made again, a new
     * code), and a host or proxy that answers 404 or 409 of its own must not set that off. A failure to connect or a
     * timeout is UNREACHABLE.
     */
    private suspend fun <T> request(
        op: String,
        keys: CloudKeys,
        extra: Map<String, String>,
        body: ByteArray?,
        read: (HttpURLConnection) -> T?,
    ): CloudResult<T> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val c = open(URL("$baseUrl/api/backup/$op")).also { connection = it }
            c.requestMethod = "POST"
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            // A redirect would carry the id and the key to another address.
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty("X-Grit-Api", API_VERSION)
            c.setRequestProperty("X-Grit-Id", keys.backupId)
            c.setRequestProperty("X-Grit-Key", keys.writeKey)
            extra.forEach(c::setRequestProperty)
            val bytes = body ?: ByteArray(0)
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val status = c.responseCode
            if (status != 200) return@withContext CloudResult.Failed(errorOf(c, status))
            read(c)?.let { CloudResult.Ok(it) } ?: CloudResult.Failed(CloudError.UNREACHABLE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            CloudResult.Failed(CloudError.UNREACHABLE)
        } catch (e: RuntimeException) {
            CloudResult.Failed(CloudError.UNREACHABLE)
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000
        const val API_VERSION = "1"
        val STATUS_ERRORS = mapOf(
            404 to CloudError.NOT_FOUND,
            409 to CloudError.TAKEN_OVER,
            426 to CloudError.UPDATE_GRIT,
            413 to CloudError.TOO_LARGE,
            429 to CloudError.RATE_LIMITED,
        )
        val DAY_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun contentType(c: HttpURLConnection): String = (c.contentType ?: "").lowercase()

        /**
         * The JSON body, or null when the answer is not JSON (the preview server's index.html, say). [error]: an answer
         * that is not a 200, whose body is in the error stream (null when it has none).
         */
        fun jsonOf(c: HttpURLConnection, error: Boolean = false): JsonElement? {
            if (!contentType(c).startsWith("application/json")) return null
            val stream = (if (error) c.errorStream else c.inputStream) ?: return null
            val text = stream.use { String(it.readBytes(), Charsets.UTF_8) }
            return try {
                Json.parseToJsonElement(text)
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        /** The error a status other than 200 means; see [request]. */
        fun errorOf(c: HttpURLConnection, status: Int): CloudError {
            val error = STATUS_ERRORS[status] ?: return CloudError.UNREACHABLE
            if (error != CloudError.NOT_FOUND && error != CloudError.TAKEN_OVER) return error
            val named = ((jsonOf(c, error = true) as? JsonObject)?.get("error") as? JsonPrimitive)?.takeIf { it.isString }?.content
            return if (named == error.name) error else CloudError.UNREACHABLE
        }

        /** A whole number of zero or more, written as a number (not the string "5"). */
        fun countOf(v: JsonElement): Long? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }

        fun copyOf(v: JsonElement): CopyInfo? {
            val o = v as? JsonObject ?: return null
            val day = (o["day"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(DAY_PATTERN::matches) ?: return null
            val savedAt = o["savedAt"]?.let(::countOf) ?: return null
            val size = o["size"]?.let(::countOf) ?: return null
            return CopyInfo(day, savedAt, size)
        }

        /** A `{}` answer (takeover, delete). */
        fun emptyAnswer(c: HttpURLConnection): Unit? = if (jsonOf(c) is JsonObject) Unit else null
    }
}
