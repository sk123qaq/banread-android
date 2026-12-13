package app.banread.sync.internal

import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ephemeral local HTTP/1.1 server for Channel 2 (LAN Direct Transfer).
 * Implemented directly over [ServerSocket] so it runs identically on Android and JVM tests.
 * Enforces a short-lived 6-digit pairing code and supports `Range: bytes=...` streaming for `/share/v1/book`.
 */
internal class EphemeralLanHttpServer(
    private val manifestJsonBytes: ByteArray,
    private val companionJsonBytes: ByteArray,
    private val bookFile: File?,
    val pairingCode: String,
    bindHost: String = "0.0.0.0",
    preferredPort: Int = 0,
    ttlMinutes: Long = 15L,
    private val maxFailedAuthAttempts: Int = DEFAULT_MAX_FAILED_AUTH_ATTEMPTS,
    maxConcurrentConnections: Int = DEFAULT_MAX_CONCURRENT_CONNECTIONS,
) : Closeable {

    private val running = AtomicBoolean(true)

    val isActive: Boolean get() = running.get() && !locked.get() && !serverSocket.isClosed
    private val serverSocket: ServerSocket = try {
        ServerSocket(preferredPort, 16, InetAddress.getByName(bindHost))
    } catch (ex: Exception) {
        BanReadLog.w("EphemeralLanHttpServer", "Preferred port $preferredPort unavailable, falling back to ephemeral port", ex)
        ServerSocket(0, 16, InetAddress.getByName(bindHost))
    }
    private val expectedCodeBytes = normalizePairingCode(pairingCode).toByteArray(Charsets.UTF_8)
    private val consecutiveAuthFailures = AtomicInteger(0)
    private val locked = AtomicBoolean(false)
    private val connectionPermits = Semaphore(maxConcurrentConnections.coerceAtLeast(1))
    private val permitLock = Object()
    private val acceptExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "banread-lan-accept").apply { isDaemon = true }
        }
    private val workers: ExecutorService =
        Executors.newFixedThreadPool(maxConcurrentConnections.coerceAtLeast(1)) { runnable ->
            Thread(runnable, "banread-lan-worker").apply { isDaemon = true }
        }
    private val reaper: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    val port: Int get() = serverSocket.localPort
    val hostForShareUrl: String = if (bindHost == "127.0.0.1") "127.0.0.1" else detectLanIpv4()

    init {
        acceptExecutor.submit { acceptLoop() }
        reaper.schedule({ close() }, ttlMinutes, TimeUnit.MINUTES)
    }

    private fun acceptLoop() {
        while (running.get() && !serverSocket.isClosed) {
            val socket = try {
                serverSocket.accept()
            } catch (ex: Exception) {
                if (running.get()) {
                    BanReadLog.w("EphemeralLanHttpServer", "LAN accept loop terminated unexpectedly", ex)
                }
                break
            }
            if (!connectionPermits.tryAcquire()) {
                rejectBusy(socket)
                continue
            }
            synchronized(permitLock) { permitLock.notifyAll() }
            val submitted = runCatching {
                workers.submit {
                    try {
                        socket.use { handleClient(it) }
                    } finally {
                        connectionPermits.release()
                        synchronized(permitLock) { permitLock.notifyAll() }
                    }
                }
            }.logFailure("EphemeralLanHttpServer", "submit LAN client worker").isSuccess
            if (!submitted) {
                connectionPermits.release()
                synchronized(permitLock) { permitLock.notifyAll() }
                runCatching { socket.close() }
            }
        }
    }

    internal fun awaitAvailablePermits(expected: Int, timeoutMs: Long = 5_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(permitLock) {
            while (connectionPermits.availablePermits() != expected) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                permitLock.wait(remaining)
            }
            return true
        }
    }

    private fun rejectBusy(socket: Socket) {
        runCatching {
            socket.soTimeout = 500
            BufferedOutputStream(socket.getOutputStream()).use { out ->
                writeJsonError(out, 503, "too_many_connections")
            }
        }.logFailure("EphemeralLanHttpServer", "write 503 busy response")
        runCatching { socket.close() }
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = BufferedOutputStream(socket.getOutputStream())

        val headerResult = readHeaderLines(input)
        if (headerResult is HeaderReadResult.TooLarge) {
            writeJsonError(out, 431, "request_header_fields_too_large")
            return
        }
        val headerLines = (headerResult as? HeaderReadResult.Ok)?.lines ?: return
        if (headerLines.isEmpty()) return
        val requestLine = headerLines.first().split(' ')
        if (requestLine.size < 2) {
            writeJsonError(out, 400, "bad_request")
            return
        }
        val method = requestLine[0].uppercase()
        val rawTarget = requestLine[1]
        if (method != "GET" && method != "HEAD") {
            writeJsonError(out, 405, "method_not_allowed")
            return
        }

        val headers = linkedMapOf<String, String>()
        for (i in 1 until headerLines.size) {
            val line = headerLines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryParams = parseQuery(if (qIdx >= 0) rawTarget.substring(qIdx + 1) else "")
        if (queryParams == null) {
            writeJsonError(out, 400, "invalid_query")
            return
        }

        val providedCode = headers["x-banread-code"]
            ?: headers["authorization"]?.removePrefix("Bearer ")?.trim()
            ?: queryParams["code"]
            ?: ""
        if (locked.get()) {
            writeJsonError(out, 429, "session_locked")
            return
        }
        if (!authMatches(providedCode)) {
            val failures = consecutiveAuthFailures.incrementAndGet()
            if (failures >= maxFailedAuthAttempts) {
                locked.set(true)
                writeJsonError(out, 429, "too_many_failed_attempts")
                out.flush()
                close()
            } else {
                writeJsonError(out, 401, "unauthorized")
            }
            return
        }
        consecutiveAuthFailures.set(0)

        val isHead = method == "HEAD"
        when (path) {
            "/share/v1/manifest" -> {
                writeBytesResponse(out, 200, "application/json; charset=utf-8", manifestJsonBytes, isHead)
            }
            "/share/v1/companion" -> {
                writeBytesResponse(out, 200, "application/json; charset=utf-8", companionJsonBytes, isHead)
            }
            "/share/v1/book" -> {
                val file = bookFile?.takeIf { it.isFile }
                if (file == null) {
                    writeJsonError(out, 404, "book_not_included")
                    return
                }
                serveFileWithRange(out, file, headers["range"], isHead)
            }
            else -> writeJsonError(out, 404, "not_found")
        }
    }

    private fun serveFileWithRange(
        out: BufferedOutputStream,
        file: File,
        rangeHeader: String?,
        head: Boolean,
    ) {
        val totalSize = file.length()
        if (rangeHeader.isNullOrBlank()) {
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Content-Length: ").append(totalSize).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.US_ASCII))
            if (!head) {
                file.inputStream().buffered().use { it.copyTo(out) }
            }
            out.flush()
            return
        }

        val parsed = parseByteRange(rangeHeader, totalSize)
        if (parsed == null) {
            val header = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */").append(totalSize).append("\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.US_ASCII))
            out.flush()
            return
        }

        val (start, end) = parsed
        val length = end - start + 1
        val header = buildString {
            append("HTTP/1.1 206 Partial Content\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(totalSize).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (!head) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(16 * 1024)
                var remaining = length
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = raf.read(buf, 0, toRead)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    remaining -= read
                }
            }
        }
        out.flush()
    }

    private fun writeBytesResponse(
        out: BufferedOutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        head: Boolean,
    ) {
        val reason = if (status == 200) "OK" else "Error"
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (!head && body.isNotEmpty()) {
            out.write(body)
        }
        out.flush()
    }

    private fun writeJsonError(out: BufferedOutputStream, status: Int, error: String) {
        val body = """{"ok":false,"error":"$error"}""".toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            416 -> "Range Not Satisfiable"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun readHeaderLines(input: BufferedInputStream): HeaderReadResult {
        val lines = mutableListOf<String>()
        val sb = StringBuilder()
        var totalRead = 0
        while (totalRead < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) {
                return if (lines.isEmpty()) HeaderReadResult.Eof else HeaderReadResult.Ok(lines)
            }
            totalRead++
            if (b == '\n'.code) {
                val line = sb.toString().trimEnd('\r')
                sb.setLength(0)
                if (line.isEmpty()) return HeaderReadResult.Ok(lines)
                lines += line
            } else {
                sb.append(b.toChar())
            }
        }
        return HeaderReadResult.TooLarge
    }

    private fun parseQuery(rawQuery: String): Map<String, String>? {
        if (rawQuery.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        return try {
            for (pair in rawQuery.split('&')) {
                val idx = pair.indexOf('=')
                val k = URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, "UTF-8")
                val v = if (idx >= 0) URLDecoder.decode(pair.substring(idx + 1), "UTF-8") else ""
                out[k] = v
            }
            out
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun parseByteRange(headerVal: String, totalSize: Long): Pair<Long, Long>? {
        if (totalSize <= 0L) return null
        val raw = headerVal.trim()
        if (!raw.startsWith("bytes=", ignoreCase = true)) return null
        val spec = raw.substring(6).trim()
        if (',' in spec || '-' !in spec) return null
        val (sStr, eStr) = spec.split('-', limit = 2).map { it.trim() }
        if (sStr.isEmpty() && eStr.isEmpty()) return null
        if (sStr.isEmpty()) {
            val suffix = eStr.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val start = maxOf(0L, totalSize - suffix)
            return start to (totalSize - 1L)
        }
        val start = sStr.toLongOrNull() ?: return null
        if (start < 0L || start >= totalSize) return null
        if (eStr.isEmpty()) return start to (totalSize - 1L)
        val end = minOf(eStr.toLongOrNull() ?: return null, totalSize - 1L)
        return if (end < start) null else start to end
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket.close() }
        runCatching { reaper.shutdownNow() }
        runCatching { acceptExecutor.shutdownNow() }
        runCatching { workers.shutdownNow() }
    }

    private sealed class HeaderReadResult {
        class Ok(val lines: List<String>) : HeaderReadResult()
        object TooLarge : HeaderReadResult()
        object Eof : HeaderReadResult()
    }

    private fun authMatches(providedCode: String): Boolean =
        MessageDigest.isEqual(
            normalizePairingCode(providedCode).toByteArray(Charsets.UTF_8),
            expectedCodeBytes,
        )

    companion object {
        private const val MAX_HEADER_BYTES = 16 * 1024
        const val DEFAULT_MAX_FAILED_AUTH_ATTEMPTS = 8
        const val DEFAULT_MAX_CONCURRENT_CONNECTIONS = 6
        fun normalizePairingCode(raw: String): String =
            raw.trim().replace("-", "").replace(" ", "")

        fun detectLanIpv4(): String {
            var tailscaleFallback: String? = null
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val host = addr.hostAddress ?: continue
                            if (addr.isSiteLocalAddress) {
                                return host
                            }
                            if (tailscaleFallback == null && SyncEndpointUrlPolicy.isTailscaleCgnatIpv4(host)) {
                                tailscaleFallback = host
                            }
                        }
                    }
                }
            }
            return tailscaleFallback ?: "127.0.0.1"
        }
    }
}
