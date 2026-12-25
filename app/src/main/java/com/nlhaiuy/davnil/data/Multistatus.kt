package com.nlhaiuy.davnil.data

import okhttp3.HttpUrl
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/** 解析 PROPFIND (Depth: 1) 的响应，不包含目录自身。 */
fun parseMultistatus(directory: HttpUrl, body: InputStream): List<DavEntry> {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }
    val document = factory.newDocumentBuilder().parse(body)
    val self = directory.pathSegments.filter { it.isNotEmpty() }

    return document.documentElement.children("response").mapNotNull { response ->
        val href = response.children("href").firstOrNull()?.textContent?.trim() ?: return@mapNotNull null
        val url = directory.resolve(href) ?: return@mapNotNull null
        // 只接受同一服务器上的条目，避免认证信息被带到别处
        if (!url.sameOrigin(directory)) return@mapNotNull null
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        if (segments == self || segments.isEmpty()) return@mapNotNull null

        val props = response.children("propstat")
            .filter { it.children("status").firstOrNull()?.textContent?.contains(" 200") == true }
            .flatMap { it.children("prop") }
        fun prop(name: String) = props.flatMap { it.children(name) }.firstOrNull()
        val isDirectory = prop("resourcetype")?.children("collection")?.isNotEmpty() == true

        DavEntry(
            name = segments.last(),
            url = url.toString(),
            isDirectory = isDirectory,
            size = prop("getcontentlength")?.textContent?.trim()?.toLongOrNull(),
            modified = prop("getlastmodified")?.textContent?.trim(),
        )
    }.sortedWith(EntryOrder)
}

fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

private fun Element.children(localName: String): List<Element> {
    val nodes = childNodes
    return (0 until nodes.length)
        .map { nodes.item(it) }
        .filterIsInstance<Element>()
        .filter { it.localName == localName && it.namespaceURI == "DAV:" }
}
