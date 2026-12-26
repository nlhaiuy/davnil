package com.nlhaiuy.davnil.ui

import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.HttpStatusException

fun describe(error: Exception): String {
    Diagnostics.record("错误", "${error.javaClass.simpleName}: ${error.message}")
    return message(error)
}

private fun message(error: Exception): String = when {
    error is HttpStatusException && error.code == 401 -> "认证失败：请检查连接 ID 和应用密码"
    error is HttpStatusException && error.code == 404 -> "路径不存在"
    error is HttpStatusException && error.code == 405 -> "同名项目已存在，或服务器不允许此操作"
    error is HttpStatusException && error.code == 412 -> "目标位置已有同名项目，未覆盖"
    error is HttpStatusException && error.code == 507 -> "云盘空间不足"
    error is HttpStatusException -> "服务器返回 ${error.code}"
    else -> "连接失败：${error.message ?: error.javaClass.simpleName}"
}
