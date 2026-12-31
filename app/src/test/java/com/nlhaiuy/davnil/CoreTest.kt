package com.nlhaiuy.davnil

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.IOException
import com.nlhaiuy.davnil.data.HttpStatusException
import com.nlhaiuy.davnil.transfer.retryable
import com.nlhaiuy.davnil.data.Account
import com.nlhaiuy.davnil.data.Capacity
import com.nlhaiuy.davnil.data.Category
import com.nlhaiuy.davnil.data.scan
import com.nlhaiuy.davnil.data.capacity
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.ServerCheck
import com.nlhaiuy.davnil.data.SortBy
import com.nlhaiuy.davnil.data.Update
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.data.sortedFor
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.findDeleted
import com.nlhaiuy.davnil.data.restore
import com.nlhaiuy.davnil.data.parseMultistatus
import com.nlhaiuy.davnil.data.safeFileName
import com.nlhaiuy.davnil.data.uniqueName
import com.nlhaiuy.davnil.player.StreamProxy
import com.nlhaiuy.davnil.player.matchSubtitles
import com.nlhaiuy.davnil.player.parseLrc
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.charset.Charset

class CoreTest {
    @Test
    fun retryOnlyTransientErrors() {
        assertTrue(retryable(IOException("Connection reset"), upload = false))
        assertTrue(retryable(HttpStatusException(503), upload = false))
        assertTrue(retryable(HttpStatusException(412), upload = true))
        assertFalse(retryable(HttpStatusException(401), upload = true))
        assertFalse(retryable(IOException("write failed: ENOSPC"), upload = false))
        assertFalse(retryable(IOException("无法写入下载目录"), upload = false))
    }

    @Test
    fun scanCollectsByCategory() = runBlocking {
        fun dir(name: String, url: String) = DavEntry(name, url, true, null, null)
        fun file(name: String) = DavEntry(name, "/$name", false, 1, null)
        val tree = mapOf(
            "/" to listOf(dir("a", "/a/"), dir(".zfs", "/.zfs/"), dir("bad", "/bad/"), file("x.JPG"), file("y.bin")),
            "/a/" to listOf(file("m.mp3"), file("d.pdf"), file(".hidden.png")),
        )
        val result = scan("/", { tree[it] ?: error(it) })
        assertEquals(listOf("x.JPG", "m.mp3", "d.pdf"), result.files.map { it.name })
        assertEquals(2, result.folders)
        assertEquals(1, result.failed)
        assertEquals(listOf("m.mp3"), result.files.filter(Category.AUDIO::matches).map { it.name })
    }

    @Test
    fun updateCheckFallsBackToReleasePage() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.url.encodedPath == "/repo/releases/latest") {
                        MockResponse.Builder().code(302).addHeader("Location", "/repo/releases/tag/v70").build()
                    } else MockResponse.Builder().code(403).build()
            }
            server.start()
            val api = server.url("/api").toString()
            val downloads = server.url("/repo/").toString()
            assertEquals(
                Update(70, "${downloads}releases/download/v70/app-release.apk"),
                Updater.latest(api, downloads, 64),
            )
            assertEquals(null, Updater.latest(api, downloads, 70))
        }
    }

    @Test
    fun parsesListing() {
        fun item(href: String, type: String = "") =
            "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>$type</D:resourcetype>" +
                "<D:getcontentlength>5</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status>" +
                "</D:propstat></D:response>"
        val xml = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">""" +
            item("/dav/", "<D:collection/>") +
            item("/dav/ep10.mkv") +
            item("/dav/ep2.mkv") +
            item("/dav/%E7%94%B5%E5%BD%B1/", "<D:collection/>") +
            item("https://evil.example/dav/x.mkv") +
            "</D:multistatus>"
        val entries = parseMultistatus("https://host/dav/".toHttpUrl(), xml.byteInputStream())
        assertEquals(listOf("电影", "ep2.mkv", "ep10.mkv"), entries.map { it.name })
        assertEquals(true, entries[0].isDirectory)
        assertEquals(5L, entries[1].size)
    }

    @Test
    fun findsAndRestoresDeletedItems() = runBlocking {
        val server = MockWebServer()
        val copies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.target
                fun item(href: String, size: Int = 1, type: String = "") =
                    "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>$type</D:resourcetype>" +
                        "<D:getcontentlength>$size</D:getcontentlength></D:prop>" +
                        "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
                fun xml(vararg items: String) = MockResponse(
                    code = 207,
                    body = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">${items.joinToString("")}</D:multistatus>""",
                )
                val base = "/dav/.zfs/snapshot/"
                // 每日快照按名称排在前面，但时间更早
                val daily = "x-daily-2026-12-20_00h00"
                val hourly = "x-every3hours-2026-12-19_00h00"
                return when {
                    request.method == "COPY" -> {
                        copies.add(target)
                        MockResponse(code = 201)
                    }
                    target == base -> xml(
                        item("$base$daily/", type = "<D:collection/>"),
                        item("$base$hourly/", type = "<D:collection/>"),
                    )
                    target == "$base$daily/a/" -> xml(item("$base$daily/a/gone", 7), item("$base$daily/a/kept"))
                    target == "$base$hourly/a/" -> xml(item("$base$hourly/a/gone", 3))
                    target == "/dav/a/" -> xml(item("/dav/a/kept"))
                    else -> MockResponse(code = 404)
                }
            }
        }
        server.start()
        val client = WebDavClient(Account(server.url("/dav/").toString(), "u", "p"))
        val directory = server.url("/dav/a/").toString()
        val found = findDeleted(client, directory)
        assertEquals(listOf("gone"), found.map { it.entry.name })
        assertEquals(7L, found[0].entry.size)
        restore(client, found[0], directory)
        server.close()
        assertEquals(listOf("/dav/.zfs/snapshot/x-daily-2026-12-20_00h00/a/gone"), copies)
    }

    @Test
    fun readsCapacityWithApiKey() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse(body = """{"result":0,"dataset":{"__ROOT__":{"quota":100,"used":25}}}"""))
        server.start()
        val client = WebDavClient(Account("https://toi.teracloud.jp/dav", "u", "p"))
        val result = capacity(client, "KEY", server.url("/"))
        val request = server.takeRequest()
        server.close()
        assertEquals(Capacity(used = 25, total = 100), result)
        assertEquals("KEY", request.headers["X-TeraCLOUD-API-KEY"])
        assertNotNull(request.headers["Authorization"])
    }

    @Test
    fun serverCheckLeavesOutPrivateDetails() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.target
                fun xml(body: String) = MockResponse(
                    code = 207, body = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">$body</D:multistatus>""",
                )
                fun item(href: String, size: Int) =
                    "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype/>" +
                        "<D:getcontentlength>$size</D:getcontentlength></D:prop>" +
                        "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
                return when {
                    target.contains(".zfs") -> MockResponse(code = 404)
                    request.method == "PROPFIND" -> xml(item("/dav/secret-photo.jpg", 300_000))
                    target.contains("width=200&height=200") -> MockResponse(body = "small")
                    else -> MockResponse(code = 400)
                }
            }
        }
        server.start()
        val client = WebDavClient(Account(server.url("/dav/").toString(), "secret-user", "secret-password"))
        val report = ServerCheck.run(client)
        server.close()
        assertEquals(true, "无法访问（404）" in report)
        assertEquals(true, "?width=200&height=200 → 缩小到 5 字节" in report)
        assertEquals(true, "?width=200 → 返回 400" in report)
        assertEquals(false, "secret" in report)
    }

    @Test
    fun matchesSubtitlesByName() {
        fun file(name: String) = DavEntry(name, "https://host/$name", false, null, null)
        val siblings = listOf(
            "ep1.mkv", "ep10.mkv", "ep1.ass", "ep1.zh.srt", "ep10.ass",
            "movie.mkv", "movie-2.mkv", "movie-2.srt",
        ).map(::file)
        assertEquals(listOf("ep1.ass", "ep1.zh.srt"), matchSubtitles(siblings[0], siblings).map { it.name })
        assertEquals(emptyList<String>(), matchSubtitles(siblings[5], siblings).map { it.name })
    }

    @Test
    fun convertsGbkToUtf8() {
        val text = "中文字幕"
        assertArrayEquals(text.toByteArray(), toUtf8(text.toByteArray(Charset.forName("GBK"))))
        assertArrayEquals(text.toByteArray(), toUtf8(text.toByteArray()))
    }

    @Test
    fun proxyForwardsRangeAndAuth() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 2-4/10").body("cde").build()
            )
            val client = WebDavClient(Account(server.url("/dav/").toString(), "u", "p"))
            StreamProxy(client, server.url("/dav/a.mkv").toString()).use { proxy ->
                val request = Request.Builder().url(proxy.url).header("Range", "bytes=2-4").build()
                OkHttpClient().newCall(request).execute().use { response ->
                    assertEquals(206, response.code)
                    assertEquals("bytes 2-4/10", response.header("Content-Range"))
                    assertEquals("cde", response.body.string())
                }
            }
            val upstream = server.takeRequest()
            assertEquals("bytes=2-4", upstream.headers["Range"])
            assertNotNull(upstream.headers["Authorization"])
        }
    }

    @Test
    fun parsesLyrics() {
        val lines = parseLrc("[ti:x]\n[00:12.50][01:00.5]副歌\n[00:01]开头")
        assertEquals(listOf(1000L, 12500L, 60500L), lines.map { it.time })
        assertEquals(listOf("开头", "副歌", "副歌"), lines.map { it.text })
    }

    @Test
    fun picksUnusedName() {
        assertEquals("a.txt", uniqueName("a.txt", emptySet()))
        assertEquals("a (2).txt", uniqueName("a.txt", setOf("a.txt", "a (1).txt")))
        assertEquals(".env (1)", uniqueName(".env", setOf(".env")))
    }

    @Test
    fun moveNeverOverwrites() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(201).build())
            val client = WebDavClient(Account(server.url("/dav/").toString(), "u", "p"))
            val source = DavEntry("a b.txt", server.url("/dav/a%20b.txt").toString(), false, null, null)
            runBlocking { client.move(source, server.url("/dav/x/").toString()) }
            val request = server.takeRequest()
            assertEquals("MOVE", request.method)
            assertEquals("F", request.headers["Overwrite"])
            assertEquals(server.url("/dav/x/a%20b.txt").toString(), request.headers["Destination"])
        }
    }

    @Test
    fun sortsKeepingFoldersFirst() {
        fun entry(name: String, size: Long, day: String, dir: Boolean = false) =
            DavEntry(name, "https://host/$name", dir, size, "$day Dec 2026 00:00:00 GMT")
        val list = listOf(
            entry("a", 1, "Fri, 25"), entry("b", 9, "Thu, 24"), entry("dir", 0, "Wed, 23", dir = true),
        )
        assertEquals(listOf("dir", "a", "b"), list.sortedFor(SortBy.NEWEST).map { it.name })
        assertEquals(listOf("dir", "b", "a"), list.sortedFor(SortBy.LARGEST).map { it.name })
    }

    @Test
    fun localNamesCannotEscapeFolder() {
        assertEquals("file", safeFileName(".."))
        assertEquals(".._a", safeFileName("../a"))
        assertEquals("歌曲.mp3", safeFileName("歌曲.mp3"))
    }

    @Test
    fun playNextFollowsCurrentInShuffleOrder() {
        // 新加的 1、2 被随机插在别处，应挪到当前的 3 后面
        val order = com.nlhaiuy.davnil.player.orderWithNext(listOf(2, 0, 3, 4, 1), current = 3, next = listOf(1, 2))
        assertEquals(listOf(0, 3, 1, 2, 4), order.toList())
    }

    /** 用本机服务器按 Range 提供 data，记录传了多少字节。 */
    private fun openRemote(data: ByteArray, name: String, block: (com.nlhaiuy.davnil.data.Archive, () -> Int) -> Unit) {
        val server = MockWebServer()
        var sent = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (start, end) = request.headers["Range"]!!.removePrefix("bytes=").split("-").map { it.toInt() }
                val part = data.copyOfRange(start, end + 1)
                sent += part.size
                return MockResponse.Builder().code(206).body(okio.Buffer().write(part)).build()
            }
        }
        server.start()
        try {
            val url = server.url("/dav/$name").toString()
            val client = WebDavClient(Account(server.url("/dav/").toString(), "u", "p"))
            val file = com.nlhaiuy.davnil.data.RemoteFile(client, url, data.size.toLong())
            com.nlhaiuy.davnil.data.Archive.open(file, name).use { block(it) { sent } }
        } finally {
            server.close()
        }
    }

    private fun com.nlhaiuy.davnil.data.Archive.text(path: String): String {
        val output = java.io.ByteArrayOutputStream()
        extract(items.first { it.path == path }, output, 1L shl 20) {}
        return output.toString("UTF-8")
    }

    @Test
    fun readsRemoteZipWithoutDownloadingIt() {
        val bytes = java.io.ByteArrayOutputStream()
        // 中文系统打的包：文件名是 GBK，且没有标记
        java.util.zip.ZipOutputStream(bytes, Charset.forName("GBK")).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("大文件.bin"))
            zip.write(java.util.Random(1).let { random -> ByteArray(4 shl 20).also(random::nextBytes) })
            zip.putNextEntry(java.util.zip.ZipEntry("资料/说明.txt"))
            zip.write("你好".toByteArray())
        }
        val data = bytes.toByteArray()
        openRemote(data, "a.zip") { archive, sent ->
            val top = com.nlhaiuy.davnil.data.childrenOf(archive.items, "")
            assertEquals(listOf("资料", "大文件.bin"), top.map { it.name })
            assertEquals("你好", archive.text("资料/说明.txt"))
            org.junit.Assert.assertTrue("下载了 ${sent()} 字节", sent() < data.size / 2)
        }
    }

    @Test
    fun readsRemoteSevenZip() {
        val channel = org.apache.commons.compress.utils.SeekableInMemoryByteChannel()
        val writer = org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(channel)
        val entry = org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry()
        entry.name = "目录/说明.txt"
        writer.putArchiveEntry(entry)
        writer.write("七".toByteArray())
        writer.closeArchiveEntry()
        writer.finish()
        val data = channel.array().copyOf(channel.size().toInt())
        writer.close()
        openRemote(data, "a.7z") { archive, _ -> assertEquals("七", archive.text("目录/说明.txt")) }
    }
}
