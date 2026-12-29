package com.nlhaiuy.davnil.ui

import kotlinx.coroutines.CancellationException
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.material3.MaterialExpressiveTheme
import com.nlhaiuy.davnil.transfer.Transfers
import com.nlhaiuy.davnil.transfer.Status
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import android.content.Context
import android.net.ConnectivityManager
import com.nlhaiuy.davnil.data.Update
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.update.AutoUpdate
import com.nlhaiuy.davnil.update.Install
import android.app.Activity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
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
import com.nlhaiuy.davnil.ThemeMode
import com.nlhaiuy.davnil.data.Category
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isInfiniCloud
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl

@Serializable
data class Browse(val directory: String, val title: String) : NavKey

@Serializable
data class Play(val directory: String, val url: String, val title: String) : NavKey

@Serializable
data class Photo(val directory: String, val url: String) : NavKey

@Serializable
data class TextFile(val url: String, val title: String) : NavKey

@Serializable
data class RestoreList(val directory: String, val title: String) : NavKey

@Serializable
data class ArchiveFile(val url: String, val title: String, val size: Long) : NavKey

@Serializable
data class PdfFile(val url: String, val title: String, val size: Long, val local: String? = null) : NavKey

@Serializable
data object OfflineFiles : NavKey

@Serializable
data object CategoryTab : NavKey

@Serializable
data class CategoryList(val category: Category) : NavKey

@Serializable
data object NowPlaying : NavKey

@Serializable
data object TransferList : NavKey

@Serializable
data object SettingsPage : NavKey

private val tabs = listOf(
    Triple(null, "文件", R.drawable.ic_folder),
    Triple(CategoryTab, "分类", R.drawable.ic_category),
    Triple(TransferList, "传输", R.drawable.ic_transfer),
    Triple(SettingsPage, "设置", R.drawable.ic_settings),
)

/** 切换标签只淡入淡出。 */
private val fadeOnly = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() } +
    NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() } +
    NavDisplay.predictivePopTransitionSpec { fadeIn() togetherWith fadeOut() }

/** 图片从中心放大打开，关闭时缩回。 */
private val zoomIn = NavDisplay.transitionSpec { (scaleIn(initialScale = 0.85f) + fadeIn()) togetherWith fadeOut() } +
    NavDisplay.popTransitionSpec { fadeIn() togetherWith (scaleOut(targetScale = 0.85f) + fadeOut()) } +
    NavDisplay.predictivePopTransitionSpec { fadeIn() togetherWith (scaleOut(targetScale = 0.85f) + fadeOut()) }

@Composable
fun DavnilApp() {
    val context = LocalContext.current
    val model: AppModel = viewModel()
    val theme by model.theme.collectAsStateWithLifecycle()
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val dynamic = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    // 页面用浅一档的灰底，列表卡片浮在上面
    val colors = dynamic.copy(background = dynamic.surfaceContainer, surface = dynamic.surfaceContainer)
    val view = LocalView.current
    SideEffect {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).apply {
            // 播放和看图页面自行管理状态栏图标颜色
            isAppearanceLightNavigationBars = !dark
        }
    }
    LaunchedEffect(dark) {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
    }
    MaterialExpressiveTheme(colorScheme = colors) {
        Surface {
            val client by model.client.collectAsStateWithLifecycle()
            val current = client
            val music = rememberMusicController()
            // 退出登录时停止播放
            LaunchedEffect(current == null, music) {
                if (current == null) music?.stopAndClear()
            }
            // 启动和切回应用时检查更新
            var update by remember { mutableStateOf<Update?>(null) }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    val found = try {
                        Updater.check(context)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 没网等情况下次回来再查
                        return@repeatOnLifecycle
                    }
                    val metered = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                    update = if (found != null && AutoUpdate.enabled(context) && !metered) {
                        // 发现就装，不弹应用自己的窗
                        AutoUpdate.installNow(context, found)
                        null
                    } else {
                        found?.takeUnless { Install.prompted(context, it.version) }
                    }
                }
            }
            val locked by model.locked.collectAsStateWithLifecycle()
            if (!locked) update?.let { found ->
                UpdateDialog(found) {
                    Install.markPrompted(context, found.version)
                    update = null
                }
            }
            if (!locked && update == null && current?.isInfiniCloud == true) AccountReminder()
            CompositionLocalProvider(LocalMusic provides music) {
                Box {
                    if (current == null) LoginScreen(model) else Navigation(model, current)
                    if (locked && current != null) LockScreen(model::unlock)
                }
            }
        }
    }
}

@Composable
private fun Navigation(model: AppModel, client: WebDavClient) {
    // 启动时回到上次所在的文件夹
    val initial = remember(client) {
        val last = model.places.lastFolder
        if (last != null && last.startsWith(client.root.toString())) ancestors(client, last)
        else listOf(Browse(client.root.toString(), "davnil"))
    }
    val backStack = rememberNavBackStack(*initial.toTypedArray())
    val folderNow = backStack.lastOrNull() as? Browse
    LaunchedEffect(folderNow) {
        if (folderNow != null) model.places.lastFolder = folderNow.directory
    }
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    val music = LocalMusic.current
    var selecting by remember { mutableStateOf(false) }
    // 全屏页面不显示底部栏
    val top = backStack.lastOrNull()
    val showTabs = !selecting &&
        (top is Browse || top == TransferList || top == SettingsPage || top == OfflineFiles ||
            top == CategoryTab || top is CategoryList)
    val showMini = showTabs && music != null && music.state.title != null

    // 标签页压在文件栈之上，切换时各层目录和滚动位置不丢
    fun selectTab(tab: NavKey?) {
        // 已经在文件页时再点一次，回到根目录
        if (tab == null && backStack.lastOrNull() is Browse) {
            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            return
        }
        while (backStack.lastOrNull().let {
                it == TransferList || it == SettingsPage || it == OfflineFiles || it == CategoryTab || it is CategoryList
            }) {
            backStack.removeAt(backStack.lastIndex)
        }
        if (tab != null) backStack.add(tab)
    }
    val shared by model.shared.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val transfers = remember { Transfers.get(context.applicationContext) }
    val queue by transfers.items.collectAsStateWithLifecycle()
    val pending = queue.count { it.status != Status.DONE }
    val anyFailed = queue.any { it.status == Status.FAILED }
    Column(Modifier.fillMaxSize()) {
    NavDisplay(
        modifier = Modifier.weight(1f)
            .then(if (showTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
        backStack = backStack,
        onBack = ::back,
        // 整页不透明地平移，不做淡入淡出：半透明叠在一起文字会重影。
        // 进入时新页从右侧盖上来，返回（含预见式返回手势）时当前页向右移开
        transitionSpec = {
            slideInHorizontally(tween(300)) { it } togetherWith slideOutHorizontally(tween(300)) { -it / 4 }
        },
        popTransitionSpec = {
            slideInHorizontally(tween(300)) { -it / 4 } togetherWith slideOutHorizontally(tween(300)) { it }
        },
        predictivePopTransitionSpec = {
            slideInHorizontally(tween(300)) { -it / 4 } togetherWith slideOutHorizontally(tween(300)) { it }
        },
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
                        // 按解码后的路径比较，服务器与本机的编码写法可能不同
                        fun path(url: String) = url.toHttpUrl().pathSegments.filter { it.isNotEmpty() }
                        fun matches(k: NavKey?) = k is Browse && path(k.directory) == path(directory)
                        while (backStack.size > 1 && !matches(backStack.lastOrNull())) {
                            backStack.removeAt(backStack.lastIndex)
                        }
                        if (!matches(backStack.lastOrNull())) backStack.add(Browse(directory, title))
                    },
                    // 防止快速连点打开两层
                    onOpen = { next -> if (backStack.lastOrNull() == key) backStack.add(next) },
                )
            }
            entry<CategoryTab>(metadata = fadeOnly) {
                CategoriesScreen(model, client) { backStack.add(CategoryList(it)) }
            }
            entry<CategoryList> { key ->
                CategoryScreen(model, client, key.category, { backStack.add(it) }, ::back)
            }
            entry<TransferList>(metadata = fadeOnly) { TransferScreen { backStack.add(OfflineFiles) } }
            entry<SettingsPage>(metadata = fadeOnly) {
                SettingsScreen(model, client) { backStack.add(OfflineFiles) }
            }
            entry<OfflineFiles> { OfflineScreen({ backStack.add(it) }, ::back) }
            entry<RestoreList> { key -> RestoreScreen(model, client, key, ::back) }
            entry<TextFile> { key -> TextScreen(client, key, ::back) }
            entry<ArchiveFile> { key -> ArchiveScreen(client, key, model.meteredThumbnails, ::back) }
            entry<PdfFile> { key -> PdfScreen(client, key, ::back) }
            entry<NowPlaying> { MusicScreen(model, client, ::back) }
            entry<Photo>(metadata = zoomIn) { key -> ImageScreen(model, client, key, ::back) }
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
    if (showTabs) ShortNavigationBar {
        for ((tab, label, icon) in tabs) {
            ShortNavigationBarItem(
                selected = when (tab) {
                    null -> top is Browse
                    CategoryTab -> top == CategoryTab || top is CategoryList
                    else -> top == tab
                },
                onClick = { selectTab(tab) },
                icon = {
                    BadgedBox(badge = {
                        // 未完成的传输数量；有失败时用醒目的错误色
                        if (tab == TransferList && pending > 0) Badge(
                            containerColor = if (anyFailed) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary,
                        ) { Text("$pending") }
                    }) { Icon(painterResource(icon), contentDescription = null) }
                },
                label = { Text(label) },
            )
        }
    }
    }
}
