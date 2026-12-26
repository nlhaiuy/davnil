package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.WebDavClient
import kotlinx.serialization.Serializable

@Serializable
data class Browse(val directory: String, val title: String) : NavKey

@Serializable
data class Play(val directory: String, val url: String, val title: String) : NavKey

@Serializable
data class Photo(val directory: String, val url: String) : NavKey

@Serializable
data object NowPlaying : NavKey

@Serializable
data object TransferList : NavKey

@Serializable
data object SettingsPage : NavKey

private val tabs = listOf(
    Triple(null, "文件", R.drawable.ic_folder),
    Triple(TransferList, "传输", R.drawable.ic_transfer),
    Triple(SettingsPage, "设置", R.drawable.ic_settings),
)

@Composable
fun DavnilApp() {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = colors) {
        Surface {
            val model: AppModel = viewModel()
            val client by model.client.collectAsStateWithLifecycle()
            val current = client
            val music = rememberMusicController()
            // 退出登录时停止播放
            LaunchedEffect(current == null, music) {
                if (current == null) music?.stopAndClear()
            }
            CompositionLocalProvider(LocalMusic provides music) {
                if (current == null) LoginScreen(model) else Navigation(model, current)
            }
        }
    }
}

@Composable
private fun Navigation(model: AppModel, client: WebDavClient) {
    val backStack = rememberNavBackStack(Browse(client.root.toString(), "davnil"))
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val music = LocalMusic.current
    var selecting by remember { mutableStateOf(false) }
    // 全屏页面不显示底部栏
    val top = backStack.lastOrNull()
    val showTabs = !selecting && (top is Browse || top == TransferList || top == SettingsPage)
    val showMini = showTabs && music != null && music.state.title != null

    // 标签页压在文件栈之上，切换时各层目录和滚动位置不丢
    fun selectTab(tab: NavKey?) {
        while (backStack.lastOrNull() == TransferList || backStack.lastOrNull() == SettingsPage) {
            backStack.removeAt(backStack.lastIndex)
        }
        if (tab != null) backStack.add(tab)
    }
    val shared by model.shared.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
    NavDisplay(
        modifier = Modifier.weight(1f)
            .then(if (showTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
        backStack = backStack,
        onBack = ::back,
        // 保存各层目录的滚动位置和 ViewModel
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<Browse> { key ->
                BrowserScreen(
                    model = model,
                    client = client,
                    key = key,
                    canGoBack = backStack.size > 1,
                    onBack = ::back,
                    onSelecting = { selecting = it },
                    // 路径导航：退回到该层；栈里没有时直接打开
                    onJump = { directory, title ->
                        fun matches(k: NavKey?) = k is Browse && k.directory.trimEnd('/') == directory.trimEnd('/')
                        while (backStack.size > 1 && !matches(backStack.lastOrNull())) {
                            backStack.removeAt(backStack.lastIndex)
                        }
                        if (!matches(backStack.lastOrNull())) backStack.add(Browse(directory, title))
                    },
                    // 防止快速连点打开两层
                    onOpen = { next -> if (backStack.lastOrNull() == key) backStack.add(next) },
                )
            }
            entry<TransferList> { TransferScreen() }
            entry<SettingsPage> { SettingsScreen(model, client) }
            entry<NowPlaying> { MusicScreen(model, client, ::back) }
            entry<Photo> { key -> ImageScreen(model, client, key, ::back) }
            entry<Play> { key -> PlayerScreen(model, client, key, ::back) }
        },
    )
    // 分享进来的文件：浏览到目标文件夹后确认上传
    val folder = top as? Browse
    if (shared.isNotEmpty() && showTabs) Surface(tonalElevation = 6.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (shared.size == 1) shared[0].name else "${shared.size} 个待上传文件",
                Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            TextButton(model::discardShared) { Text("取消") }
            TextButton({ folder?.let { model.uploadShared(it.directory) } }, enabled = folder != null) {
                Text("上传到这里")
            }
        }
    }
    if (showMini) Box(Modifier.consumeWindowInsets(WindowInsets.navigationBars)) {
        MiniPlayer(music!!) {
            if (backStack.lastOrNull() != NowPlaying) backStack.add(NowPlaying)
        }
    }
    if (showTabs) NavigationBar {
        for ((tab, label, icon) in tabs) {
            NavigationBarItem(
                selected = if (tab == null) top is Browse else top == tab,
                onClick = { selectTab(tab) },
                icon = { Icon(painterResource(icon), contentDescription = null) },
                label = { Text(label) },
            )
        }
    }
    }
}
