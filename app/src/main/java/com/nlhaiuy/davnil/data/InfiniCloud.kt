package com.nlhaiuy.davnil.data

/** InfiniCLOUD（原 TeraCLOUD）特有的功能。 */
const val INFINICLOUD_MY_PAGE = "https://infini-cloud.net/en/modules/mypage/"

val WebDavClient.isInfiniCloud: Boolean
    get() = root.host.endsWith(".teracloud.jp") || root.host.endsWith(".infini-cloud.net")

private val thumbnailExtensions = setOf("jpg", "jpeg", "png")

/** 服务器生成的缩小图地址，保持比例、放进 side×side 以内；不支持时返回 null。 */
fun WebDavClient.thumbnailUrl(entry: DavEntry, side: Int = 720): String? =
    if (isInfiniCloud && entry.name.substringAfterLast('.', "").lowercase() in thumbnailExtensions) {
        "${entry.url}?width=$side&height=$side"
    } else null
