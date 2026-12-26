package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.data.WebDavClient
import kotlinx.serialization.Serializable

@Serializable
data class Browse(val directory: String, val title: String) : NavKey

@Serializable
data class Play(val directory: String, val url: String, val title: String) : NavKey

@Serializable
data class Photo(val directory: String, val url: String) : NavKey

@Composable
fun DavnilApp() {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = colors) {
        Surface {
            val model: AppModel = viewModel()
            val client by model.client.collectAsStateWithLifecycle()
            val current = client
            if (current == null) LoginScreen(model) else Navigation(model, current)
        }
    }
}

@Composable
private fun Navigation(model: AppModel, client: WebDavClient) {
    val backStack = rememberNavBackStack(Browse(client.root.toString(), "davnil"))
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
    NavDisplay(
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
                    // 防止快速连点打开两层
                    onOpen = { next -> if (backStack.lastOrNull() == key) backStack.add(next) },
                )
            }
            entry<Photo> { key -> ImageScreen(model, client, key, ::back) }
            entry<Play> { key -> PlayerScreen(model, client, key, ::back) }
        },
    )
}
