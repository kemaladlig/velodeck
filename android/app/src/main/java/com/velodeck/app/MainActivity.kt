package com.velodeck.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.velodeck.app.core.ConnectionClient
import com.velodeck.app.core.ConnectionStatus
import com.velodeck.app.core.DeckMode
import com.velodeck.app.features.CameraStreamScreen
import com.velodeck.app.features.ConnectScreen
import com.velodeck.app.features.CustomControllerScreen
import com.velodeck.app.features.FileTransferScreen
import com.velodeck.app.features.GamepadScreen
import com.velodeck.app.features.HomeScreen
import com.velodeck.app.features.MacroDeckScreen
import com.velodeck.app.features.RaceWheelScreen
import com.velodeck.app.features.RemoteDesktopScreen
import com.velodeck.app.features.SystemMonitorScreen
import com.velodeck.app.features.TouchpadScreen
import com.velodeck.app.ui.theme.VeloColors
import com.velodeck.app.ui.theme.VeloDeckTheme

class MainActivity : ComponentActivity() {
    var volumeKeyHandler: ((isUp: Boolean) -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VeloDeckTheme {
                VeloDeckApp()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val handler = volumeKeyHandler
            if (handler != null) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    if (handler(code == KeyEvent.KEYCODE_VOLUME_UP)) {
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
fun VeloDeckApp() {
    val context = LocalContext.current
    val client = remember { ConnectionClient(context.applicationContext) }
    val status by client.status.collectAsStateWithLifecycle()
    val navController = rememberNavController()

    DisposableEffect(Unit) {
        onDispose { client.disconnect() }
    }

    LaunchedEffect(status) {
        val route = navController.currentBackStackEntry?.destination?.route
        if (status is ConnectionStatus.Connected && route == "connect") {
            navController.navigate("home") {
                popUpTo("connect") { inclusive = true }
            }
            val autoMode = client.consumePendingAutoLaunchMode()
            if (autoMode != null && autoMode != DeckMode.HOME) {
                client.setMode(autoMode)
                navController.navigate(autoMode.wireName)
            }
        } else if ((status is ConnectionStatus.Disconnected || status is ConnectionStatus.Error) && route != "connect") {
            navController.navigate("connect") {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VeloColors.Canvas)
    ) {
        NavHost(
            navController = navController,
            startDestination = "connect",
            modifier = Modifier.fillMaxSize(),
            enterTransition = { fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 10 } },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 12 } },
            popExitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(200)) { it / 10 } }
        ) {
        composable("connect") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = false)
            ConnectScreen(client = client, status = status)
        }
        composable("home") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
            LaunchedEffect(Unit) { client.setMode(DeckMode.HOME) }
            HomeScreen(
                client = client,
                status = status,
                onOpenMode = { mode ->
                    client.setMode(mode)
                    navController.navigate(mode.wireName)
                }
            )
        }
        composable("race") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, immersive = true, keepScreenOn = true)
            RaceWheelScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("gamepad") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, immersive = true, keepScreenOn = true)
            GamepadScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("custom_pad") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, immersive = true, keepScreenOn = true)
            CustomControllerScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("touchpad") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
            TouchpadScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("camera") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = true, keepScreenOn = true)
            CameraStreamScreen(
                client = client,
                onBack = {
                    client.stopCameraStream()
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("screen") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, immersive = true, keepScreenOn = true)
            RemoteDesktopScreen(
                client = client,
                onBack = {
                    client.stopScreenStream()
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("files") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
            FileTransferScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("macros") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
            MacroDeckScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
        composable("monitor") {
            ScreenModeEffect(orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
            SystemMonitorScreen(
                client = client,
                onBack = {
                    client.setMode(DeckMode.HOME)
                    navController.popBackStack()
                }
            )
        }
    }

        val reconnecting = status as? ConnectionStatus.Reconnecting
        if (reconnecting != null) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VeloColors.Glass,
                border = BorderStroke(1.dp, VeloColors.Amber.copy(alpha = 0.75f)),
                modifier = Modifier
                    .safeDrawingPadding()
                    .padding(top = 12.dp)
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = VeloColors.Amber
                    )
                    Text(
                        text = "Yeniden bağlanıyor (${reconnecting.attempt}/5)...",
                        style = MaterialTheme.typography.labelLarge,
                        color = VeloColors.Amber
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenModeEffect(
    orientation: Int,
    immersive: Boolean,
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    DisposableEffect(orientation, immersive, keepScreenOn) {
        val activity = context as? Activity
        if (activity != null) {
            activity.requestedOrientation = orientation

            if (keepScreenOn) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            if (immersive) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }
}
