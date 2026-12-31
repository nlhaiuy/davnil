package com.nlhaiuy.davnil.transfer

import com.nlhaiuy.davnil.data.HttpStatusException
import java.io.FileNotFoundException
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** 每次重试前等待的秒数；用完还不行就记为失败。 */
val RETRY_DELAYS = longArrayOf(2, 5, 15, 30, 60)

/** 过一会儿可能自己好的错误：网络中断、超时、服务器忙。权限、空间不足这类重试没用。 */
fun retryable(e: Exception, upload: Boolean): Boolean = when (e) {
    // 412：上传时刚好出现了同名文件，换个名字再传
    is HttpStatusException -> e.code in setOf(408, 429, 500, 502, 503, 504) || (upload && e.code == 412)
    is FileNotFoundException, is SSLHandshakeException, is SSLPeerUnverifiedException -> false
    is IOException -> !e.message.orEmpty().let { "ENOSPC" in it || it.startsWith("无法") || it == "未登录" }
    else -> false
}
