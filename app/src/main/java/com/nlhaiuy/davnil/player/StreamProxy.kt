package com.nlhaiuy.davnil.player

import com.nlhaiuy.davnil.data.WebDavClient
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * 只监听本机的代理：mpv 访问 127.0.0.1，由 OkHttp 带认证向服务器取数据。
 * 密码不进入 mpv，TLS 证书按系统规则校验。路径带随机令牌，其他应用无法猜到。
 */
class StreamProxy(
    private val client: WebDavClient,
    private val remote: String,
    private val onRangeUnsupported: () -> Unit = {},
) : Closeable {
    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newCachedThreadPool()
    private val path = "/${UUID.randomUUID()}/video"

    val url: String = "http://127.0.0.1:${server.localPort}$path"

    init {
        thread(name = "stream-proxy", isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                workers.execute { serve(socket) }
            }
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.use { handle(it) }
        } catch (_: IOException) {
            // 拖动进度时 mpv 会直接断开连接，属正常情况
        }
    }

    private fun handle(socket: Socket) {
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val requestLine = input.readLine()?.split(' ') ?: return
        var range: String? = null
        while (true) {
            val line = input.readLine()
            if (line.isNullOrEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val output = socket.getOutputStream()
        val method = requestLine.getOrNull(0)
        if (requestLine.getOrNull(1) != path || (method != "GET" && method != "HEAD")) {
            output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }

        val target: HttpUrl = remote.toHttpUrl()
        val request = client.request(target)
            .header("Accept-Encoding", "identity")
            .apply { if (range != null) header("Range", range) }
            .apply { if (method == "HEAD") head() }
            .build()

        client.http.newCall(request).execute().use { response ->
            if (range != null && range != "bytes=0-" && response.code == 200) onRangeUnsupported()
            val head = buildString {
                append("HTTP/1.1 ${response.code} ${response.message.ifEmpty { "OK" }}\r\n")
                for (name in listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")) {
                    response.header(name)?.let { append("$name: $it\r\n") }
                }
                append("Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            if (method == "GET") response.body.byteStream().copyTo(output, 64 * 1024)
        }
    }

    override fun close() {
        server.close()
        workers.shutdownNow()
    }
}
