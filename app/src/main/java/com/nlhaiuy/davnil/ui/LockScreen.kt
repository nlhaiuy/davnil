package com.nlhaiuy.davnil.ui

import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import android.app.Activity
import android.graphics.drawable.ColorDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/** 盖在界面上的解锁页，验证通过前拦截触摸和返回。 */
@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val activity = LocalContext.current as Activity
    val cancel = remember { arrayOf(CancellationSignal()) }
    fun authenticate() {
        cancel[0].cancel()
        cancel[0] = CancellationSignal()
        BiometricPrompt.Builder(activity)
            .setTitle("解锁 davnil")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
            .authenticate(
                cancel[0], activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
                },
            )
    }
    DisposableEffect(Unit) {
        authenticate()
        onDispose { cancel[0].cancel() }
    }
    // 弹窗和底部面板是独立窗口，锁定页也要用窗口，才能盖在它们上面
    Dialog(
        // 返回键退到桌面
        onDismissRequest = { activity.moveTaskToBack(true) },
        properties = DialogProperties(
            dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        ),
    ) {
        val window = (LocalView.current.parent as DialogWindowProvider).window
        val view = LocalView.current
        val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        val background = MaterialTheme.colorScheme.surface.toArgb()
        SideEffect {
            window.setLayout(MATCH_PARENT, MATCH_PARENT)
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            window.setBackgroundDrawable(ColorDrawable(background))
            // 连状态栏和导航栏区域一起盖住
            window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("davnil 已锁定", style = MaterialTheme.typography.titleLarge)
                Button({ authenticate() }, Modifier.padding(top = 24.dp)) { Text("解锁") }
            }
        }
    }
}
