package com.nlhaiuy.davnil.update

import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import kotlin.system.exitProcess

/** 由 Shizuku 在 shell 身份的独立进程里运行。 */
@Keep
class InstallerService : IInstaller.Stub() {
    override fun destroy() = exitProcess(0)

    override fun install(apk: ParcelFileDescriptor, size: Long, relaunch: Boolean): String {
        // 装好的一刻应用进程就被杀掉，重新打开要放在独立的 sh 里接着做
        val start = if (relaunch) "am start -n com.nlhaiuy.davnil/.MainActivity >/dev/null 2>&1" else ":"
        val script = "out=\$(pm install -r -S $size 2>&1); case \"\$out\" in *Success*) $start;; esac; echo \"\$out\""
        val process = ProcessBuilder("sh", "-c", script).start()
        process.outputStream.use { output -> ParcelFileDescriptor.AutoCloseInputStream(apk).use { it.copyTo(output) } }
        val result = process.inputStream.bufferedReader().readText()
        process.waitFor()
        return result.trim()
    }
}
