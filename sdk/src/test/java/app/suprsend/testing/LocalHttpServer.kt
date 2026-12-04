package app.suprsend.testing

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A minimal HTTP/1.1 server on localhost for tests of the real HTTP code (`com.sun.net.httpserver` isn't on the
 * Android unit-test classpath). Each connection gets one request, answered by [handler].
 */
internal class LocalHttpServer : Closeable {

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    /** [contentLength] overrides the declared length (to fake a huge body); [delayMillis] stalls before replying. */
    class Reply(
        val code: Int,
        val body: ByteArray = ByteArray(0),
        val delayMillis: Long = 0,
        val contentLength: Long? = null
    ) {
        constructor(code: Int, body: String) : this(code, body.toByteArray(Charsets.UTF_8))
    }

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    val port: Int get() = socket.localPort

    fun url(path: String = "/v2/event") = "http://127.0.0.1:$port$path"

    val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    var handler: (Request) -> Reply = { Reply(200, "{}") }

    init {
        thread(isDaemon = true, name = "local-http-server") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true) { client.use { serve(it) } }
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            val input = BufferedInputStream(client.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                headers[line.substring(0, colon).trim().toLowerCase(Locale.ROOT)] = line.substring(colon + 1).trim()
            }
            val length = headers["content-length"]?.toInt() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            val request = Request(parts[0], parts[1], headers, body)
            requests.add(request)

            val reply = handler(request)
            if (reply.delayMillis > 0) Thread.sleep(reply.delayMillis)
            val head = "HTTP/1.1 ${reply.code} Test\r\n" +
                "Content-Length: ${reply.contentLength ?: reply.body.size.toLong()}\r\n" +
                "Connection: close\r\n\r\n"
            val out = client.getOutputStream()
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.write(reply.body)
            out.flush()
        } catch (e: Exception) {
            // The client went away first (for example after a timeout).
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (line.isEmpty()) null else line.toString()
            if (c == '\n'.toInt()) return line.toString().trimEnd('\r')
            line.append(c.toChar())
        }
    }

    override fun close() {
        socket.close()
    }
}
