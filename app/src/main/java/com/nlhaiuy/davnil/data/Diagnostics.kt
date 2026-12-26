package com.nlhaiuy.davnil.data

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 本机错误日志，只在用户自己复制时才会离开手机。 */
object Diagnostics {
    private const val LIMIT = 40_000
    private var file: File? = null

    fun install(context: Context) {
        file = File(context.filesDir, "errors.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record("闪退", error.stackTraceToString().take(8_000))
            previous?.uncaughtException(thread, error)
        }
    }

    @Synchronized
    fun record(source: String, message: String) {
        val target = file ?: return
        runCatching {
            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
            target.appendText("$time [$source] ${message.trim()}\n")
            // 只保留最近的内容
            if (target.length() > LIMIT * 2) target.writeText(target.readText().takeLast(LIMIT))
        }
    }

    @Synchronized
    fun read(): String = runCatching { file?.readText()?.takeLast(LIMIT) }.getOrNull().orEmpty()

    @Synchronized
    fun clear() {
        file?.delete()
    }
}
