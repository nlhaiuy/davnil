package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.R

private val outer = 20.dp
private val inner = 4.dp

/** 成组列表：组的首尾是大圆角，中间是小圆角。 */
fun Modifier.groupItem(index: Int, count: Int): Modifier {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return padding(start = 12.dp, end = 12.dp, bottom = 2.dp).clip(RoundedCornerShape(top, top, bottom, bottom))
}

/** 成组列表里行的底色，比页面背景亮一层。 */
@Composable
fun groupColors() = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright)

/** 一张圆角卡片，里面的 ListItem 自动用卡片底色。 */
@Composable
fun Group(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = colors.copy(surface = colors.surfaceBright)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(outer))
                .background(colors.surfaceBright).padding(vertical = 4.dp),
        ) { content() }
    }
}

/** 按文件类型区分颜色的图标块。 */
@Composable
fun TypeBadge(icon: Int, modifier: Modifier = Modifier.size(48.dp)) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = typeColors(icon)
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(background), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(26.dp), tint = foreground)
    }
}

@Composable
fun typeColors(icon: Int): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (icon) {
        R.drawable.ic_folder -> colors.primaryContainer to colors.onPrimaryContainer
        R.drawable.ic_video, R.drawable.ic_image -> colors.tertiaryContainer to colors.onTertiaryContainer
        R.drawable.ic_music -> colors.secondaryContainer to colors.onSecondaryContainer
        R.drawable.ic_pdf -> colors.errorContainer to colors.onErrorContainer
        else -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Loading(modifier: Modifier = Modifier) = LoadingIndicator(modifier.size(64.dp))
