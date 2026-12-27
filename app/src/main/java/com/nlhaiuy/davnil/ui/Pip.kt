package com.nlhaiuy.davnil.ui

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R

private const val ACTION_TOGGLE = "com.nlhaiuy.davnil.PIP_TOGGLE"

class Pip(val active: Boolean, val enter: () -> Unit)

/** 播放中回到桌面时自动缩成小窗，小窗上可以暂停。 */
@Composable
fun rememberPip(
    activity: ComponentActivity,
    model: AppModel,
    playing: Boolean,
    paused: Boolean,
    aspect: Double?,
    onToggle: () -> Unit,
): Pip {
    var active by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    val toggle by rememberUpdatedState(onToggle)

    fun params(autoEnter: Boolean): PictureInPictureParams {
        val label = if (paused) "播放" else "暂停"
        val action = RemoteAction(
            Icon.createWithResource(activity, if (paused) R.drawable.ic_play else R.drawable.ic_pause),
            label, label,
            PendingIntent.getBroadcast(
                activity, 0, Intent(ACTION_TOGGLE).setPackage(activity.packageName),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        // 系统只接受这个范围内的宽高比
        val ratio = (aspect ?: (16.0 / 9)).coerceIn(0.42, 2.39)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setActions(listOf(action))
            .setAutoEnterEnabled(autoEnter)
            .build()
    }

    LaunchedEffect(playing, paused, aspect) { activity.setPictureInPictureParams(params(playing)) }

    DisposableEffect(Unit) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            active = info.isInPictureInPictureMode
            // 小窗时界面看不到，按离开应用计算应用锁
            if (info.isInPictureInPictureMode) model.onLeave()
            else if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) model.onReturn()
        }
        activity.addOnPictureInPictureModeChangedListener(listener)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = toggle()
        }
        ContextCompat.registerReceiver(
            activity, receiver, IntentFilter(ACTION_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(listener)
            activity.unregisterReceiver(receiver)
            // 离开播放页后不再自动进小窗
            activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
        }
    }

    return Pip(active) { activity.enterPictureInPictureMode(params(playing)) }
}
