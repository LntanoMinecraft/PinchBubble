package com.lntano.pinchbubble

import android.graphics.Color
import android.os.Bundle
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.lntano.pinchbubble.data.ThemeMode
import com.lntano.pinchbubble.data.UiPreferences
import com.lntano.pinchbubble.data.XposedServiceBridge
import com.lntano.pinchbubble.ui.AboutScreen
import com.lntano.pinchbubble.ui.AppFilterScreen
import com.lntano.pinchbubble.ui.MainScreen
import com.lntano.pinchbubble.ui.theme.PinchBubbleTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class RootRoute {
    MAIN,
    APP_FILTER,
    ABOUT,
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        XposedServiceBridge.ensureRegistered()

        setContent {
            var appearance by remember { mutableStateOf(UiPreferences.readAppearance(this)) }
            val config by XposedServiceBridge.config.collectAsState()
            val scope = rememberCoroutineScope()

            // 原生级实色预测性返回导航栈（零 Crossfade 闪屏/鬼影）
            val backStack = remember { mutableStateListOf(RootRoute.MAIN) }
            var activeGestureRoute by remember { mutableStateOf<RootRoute?>(null) }
            var enteringRoute by remember { mutableStateOf<RootRoute?>(null) }
            var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
            var isCommittingBack by remember { mutableStateOf(false) }

            val dragProgress = remember { Animatable(0f) }
            val commitAnim = remember { Animatable(0f) }
            val enterAnim = remember { Animatable(1f) }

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

            fun pushRoute(target: RootRoute) {
                if (backStack.lastOrNull() == target || isCommittingBack) return
                scope.launch {
                    enterAnim.snapTo(0f)
                    Snapshot.withMutableSnapshot {
                        enteringRoute = target
                        backStack.add(target)
                    }
                    enterAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                    )
                    Snapshot.withMutableSnapshot {
                        enteringRoute = null
                    }
                }
            }

            fun commitBack(route: RootRoute, fromDrag: Boolean) {
                if (isCommittingBack || backStack.size <= 1) return
                isCommittingBack = true
                scope.launch {
                    if (!fromDrag) {
                        swipeEdge = BackEventCompat.EDGE_LEFT
                        dragProgress.snapTo(0f)
                    }
                    commitAnim.snapTo(0f)
                    Snapshot.withMutableSnapshot {
                        activeGestureRoute = route
                    }
                    commitAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    )
                    Snapshot.withMutableSnapshot {
                        if (backStack.size > 1) {
                            backStack.removeAt(backStack.lastIndex)
                        }
                        activeGestureRoute = null
                    }
                    dragProgress.snapTo(0f)
                    commitAnim.snapTo(0f)
                    isCommittingBack = false
                }
            }

            PredictiveBackHandler(enabled = backStack.size > 1) { progressFlow ->
                val topRoute = backStack.lastOrNull() ?: return@PredictiveBackHandler
                try {
                    progressFlow.collect { event ->
                        if (isCommittingBack) return@collect
                        if (activeGestureRoute != topRoute) {
                            Snapshot.withMutableSnapshot {
                                activeGestureRoute = topRoute
                            }
                        }
                        swipeEdge = event.swipeEdge
                        dragProgress.snapTo(event.progress)
                    }
                    commitBack(topRoute, fromDrag = true)
                } catch (_: CancellationException) {
                    if (!isCommittingBack) {
                        dragProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                        )
                        Snapshot.withMutableSnapshot {
                            if (activeGestureRoute == topRoute) {
                                activeGestureRoute = null
                            }
                        }
                    }
                }
            }

            PinchBubbleTheme(appearance = appearance) {
                val scheme = MaterialTheme.colorScheme
                val density = LocalDensity.current
                val maxDragOffsetPx = with(density) { 32.dp.toPx() }
                val cornerRadiusMaxPx = with(density) { 28.dp.toPx() }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scheme.surface),
                ) {
                    val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                    val topRoute = backStack.last()
                    val underRoute = if (backStack.size > 1) backStack[backStack.lastIndex - 1] else null

                    val visibleRoutes = remember(underRoute, topRoute, activeGestureRoute, enteringRoute) {
                        if (underRoute != null && (activeGestureRoute == topRoute || enteringRoute == topRoute)) {
                            listOf(underRoute, topRoute)
                        } else {
                            listOf(topRoute)
                        }
                    }

                    for (route in visibleRoutes) {
                        key(route) {
                            val isTop = route == topRoute
                            val isExitingTop = isTop && route == activeGestureRoute
                            val isEnteringTop = isTop && route == enteringRoute
                            val isUnder = !isTop

                            val layerModifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    when {
                                        isEnteringTop -> {
                                            val p = enterAnim.value
                                            translationX = (1f - p) * widthPx
                                            alpha = 1f
                                            shadowElevation = 0f
                                            clip = false
                                        }

                                        isExitingTop -> {
                                            val dir = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                                            val drag = dragProgress.value
                                            val commit = commitAnim.value
                                            val scale = lerp(1f, 0.88f, drag)
                                            val dragTx = dir * maxDragOffsetPx * drag
                                            val exitTargetTx = dir * widthPx
                                            translationX = lerp(dragTx, exitTargetTx, commit)
                                            scaleX = scale
                                            scaleY = scale
                                            alpha = if (commit > 0.85f) {
                                                lerp(1f, 0f, (commit - 0.85f) / 0.15f)
                                            } else {
                                                1f
                                            }
                                            val cornerDp = (cornerRadiusMaxPx * drag) / density.density
                                            shape = RoundedCornerShape(cornerDp.dp)
                                            clip = drag > 0.001f || commit > 0.001f
                                        }

                                        isUnder && enteringRoute == topRoute -> {
                                            val p = enterAnim.value
                                            translationX = lerp(0f, -0.22f * widthPx, p)
                                            alpha = 1f
                                            clip = false
                                        }

                                        isUnder && activeGestureRoute == topRoute -> {
                                            val drag = dragProgress.value
                                            val commit = commitAnim.value
                                            val reveal = lerp(drag, 1f, commit)
                                            val underScale = lerp(0.94f, 1f, reveal)
                                            scaleX = underScale
                                            scaleY = underScale
                                            alpha = 1f
                                            clip = false
                                        }

                                        else -> {
                                            translationX = 0f
                                            scaleX = 1f
                                            scaleY = 1f
                                            alpha = 1f
                                            clip = false
                                        }
                                    }
                                }

                            Box(modifier = layerModifier) {
                                when (route) {
                                    RootRoute.MAIN -> MainScreen(
                                        appearance = appearance,
                                        config = config,
                                        onConfigChange = { next ->
                                            XposedServiceBridge.writeConfig(this@MainActivity, next)
                                        },
                                        onAppearanceChange = { next ->
                                            appearance = next
                                            UiPreferences.writeAppearance(this@MainActivity, next)
                                        },
                                        onOpenAppFilter = { pushRoute(RootRoute.APP_FILTER) },
                                        onOpenAbout = { pushRoute(RootRoute.ABOUT) },
                                    )

                                    RootRoute.APP_FILTER -> AppFilterScreen(
                                        config = config,
                                        onConfigChange = { next ->
                                            XposedServiceBridge.writeConfig(this@MainActivity, next)
                                        },
                                        onBack = { commitBack(RootRoute.APP_FILTER, fromDrag = false) },
                                    )

                                    RootRoute.ABOUT -> AboutScreen(
                                        onBack = { commitBack(RootRoute.ABOUT, fromDrag = false) },
                                    )
                                }

                                // 底层视差暗色遮罩（随返回进度或进入进度平滑消散/加深）
                                if (isUnder && (activeGestureRoute == topRoute || enteringRoute == topRoute)) {
                                    val scrimAlpha = if (activeGestureRoute == topRoute) {
                                        val reveal = lerp(dragProgress.value, 1f, commitAnim.value)
                                        lerp(0.32f, 0f, reveal)
                                    } else {
                                        lerp(0f, 0.22f, enterAnim.value)
                                    }
                                    if (scrimAlpha > 0.001f) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    androidx.compose.ui.graphics.Color.Black.copy(
                                                        alpha = scrimAlpha,
                                                    ),
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
