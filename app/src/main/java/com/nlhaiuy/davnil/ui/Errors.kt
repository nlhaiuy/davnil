package com.nlhaiuy.davnil.ui

import com.nlhaiuy.davnil.data.HttpStatusException

fun describe(error: Exception): String = when {
    error is HttpStatusException && error.code == 401 -> "认证失败：请检查连接 ID 和应用密码"
    error is HttpStatusException && error.code == 404 -> "路径不存在"
    error is HttpStatusException -> "服务器返回 ${error.code}"
    else -> "连接失败：${error.message ?: error.javaClass.simpleName}"
}
