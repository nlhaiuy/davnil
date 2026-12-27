package com.nlhaiuy.davnil.player

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import java.util.UUID

private const val PLAY_NEXT = "davnil.playNext"

/** 标记“下一首播放”添加的歌曲，播放服务据此调整随机顺序。 */
fun MediaItem.markedPlayNext(): MediaItem {
    val extras = Bundle().apply { putString(PLAY_NEXT, UUID.randomUUID().toString()) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** 把 next 挪到随机顺序里当前这首的后面，其余的相对顺序不变。 */
internal fun orderWithNext(order: List<Int>, current: Int, next: List<Int>): IntArray {
    val rest = order.filter { it !in next }
    val at = rest.indexOf(current) + 1
    return (rest.take(at) + next + rest.drop(at)).toIntArray()
}

/** 随机播放时新歌默认插在随机位置，这里让“下一首播放”的紧接着播。 */
fun keepPlayNext(player: ExoPlayer) {
    val handled = HashSet<String>()
    player.addListener(object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            val added = (0 until player.mediaItemCount).filter {
                val token = player.getMediaItemAt(it).mediaMetadata.extras?.getString(PLAY_NEXT)
                token != null && handled.add(token)
            }
            val current = player.currentMediaItemIndex
            if (added.isEmpty() || !player.shuffleModeEnabled || current in added) return
            val now = player.currentTimeline
            val order = generateSequence(now.getFirstWindowIndex(true).takeIf { it >= 0 }) { index ->
                now.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true).takeIf { it >= 0 }
            }.toList()
            player.setShuffleOrder(
                ShuffleOrder.DefaultShuffleOrder(orderWithNext(order, current, added), System.nanoTime())
            )
        }
    })
}
