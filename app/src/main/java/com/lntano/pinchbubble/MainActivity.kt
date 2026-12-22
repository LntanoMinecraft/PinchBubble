package com.lntano.pinchbubble

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.lntano.pinchbubble.data.ThemeMode
import com.lntano.pinchbubble.data.UiPreferences
import com.lntano.pinchbubble.data.XposedServiceBridge
import com.lntano.pinchbubble.ui.AboutScreen
import com.lntano.pinchbubble.ui.MainScreen
import com.lntano.pinchbubble.ui.theme.PinchBubbleTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        XposedServiceBridge.ensureRegistered()

        setContent {
            var appearance by remember { mutableStateOf(UiPreferences.readAppearance(this)) }
            var showAbout by rememberSaveable { mutableStateOf(false) }

            val darkTheme = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            BackHandler(enabled = showAbout) {
                showAbout = false
            }

            PinchBubbleTheme(appearance = appearance) {
                Crossfade(targetState = showAbout, label = "rootScreen") { aboutVisible ->
                    if (aboutVisible) {
                        AboutScreen(onBack = { showAbout = false })
                    } else {
                        MainScreen(
                            appearance = appearance,
                            onAppearanceChange = { next ->
                                appearance = next
                                UiPreferences.writeAppearance(this, next)
                            },
                            onOpenAbout = { showAbout = true },
                        )
                    }
                }
            }
        }
    }
}
