package com.nlhaiuy.davnil.player

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface Sleep {
    data class At(val time: Long) : Sleep
    data object EndOfTrack : Sleep
}

/** 界面和播放服务在同一进程，直接共享状态。 */
object SleepTimer {
    private val _state = MutableStateFlow<Sleep?>(null)
    val state = _state.asStateFlow()

    fun after(minutes: Int) {
        _state.value = Sleep.At(SystemClock.elapsedRealtime() + minutes * 60_000L)
    }

    fun endOfTrack() {
        _state.value = Sleep.EndOfTrack
    }

    fun cancel() {
        _state.value = null
    }
}
