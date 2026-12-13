package com.velodeck.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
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
import com.velodeck.app.features.PcMediaScreen
import com.velodeck.app.features.RaceWheelScreen
import com.velodeck.app.features.RemoteDesktopScreen
import com.velodeck.app.features.SystemMonitorScreen
import com.velodeck.app.features.TouchpadScreen
import com.velodeck.app.features.VolumeMixerScreen
import com.velodeck.app.ui.theme.VeloColors
import com.velodeck.app.ui.theme.VeloDeckTheme

class MainActivity : ComponentActivity() {
    var volumeKeyHandler: ((isUp: Boolean) -> Boolean)? = null
    var unbufferedTouchEnabled: Boolean = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (unbufferedTouchEnabled && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            runCatching { window?.decorView?.requestUnbufferedDispatch(ev) }
        }
        return super.dispatchTouchEvent(ev)
    }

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
    val activity = context as? Activity
    val client = remember { ConnectionClient(context.applicationContext) }
    val status by client.status.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route

    DisposableEffect(Unit) {
        onDispose { client.disconnect() }
    }

    DisposableEffect(currentRoute, activity, lifecycleOwner) {
        val (orientation, immersive, keepOn) = when (currentRoute) {
            "connect" -> Triple(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, false, false)
            "race", "gamepad", "custom_pad" -> Triple(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, true, true)
            "camera" -> Triple(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, true, true)
            "screen" -> Triple(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, true, true)
            else -> Triple(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, false, true)
        }
        val useUnbuffered = currentRoute in setOf("screen", "touchpad")
        val useLowLatencyWifi = currentRoute in setOf("screen", "touchpad", "race", "gamepad", "custom_pad")
        val mainAct = activity as? MainActivity
        val applyMode: () -> Unit = {
            if (activity != null) {
                applyScreenMode(activity, orientation, immersive, keepOn)
            }
            mainAct?.unbufferedTouchEnabled = useUnbuffered
            client.setLowLatencyWifi(useLowLatencyWifi)
        }
        applyMode()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                applyMode()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                mainAct?.unbufferedTouchEnabled = false
                client.setLowLatencyWifi(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            mainAct?.unbufferedTouchEnabled = false
            client.setLowLatencyWifi(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun returnHome() {
        if (activity != null) {
            applyScreenMode(activity, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, immersive = false, keepScreenOn = true)
        }
        client.setMode(DeckMode.HOME)
        navController.popBackStack()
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
            enterTransition = {
                fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 32 }
            },
            exitTransition = { fadeOut(tween(140)) },
            popEnterTransition = {
                fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 32 }
            },
            popExitTransition = { fadeOut(tween(140)) }
        ) {
        composable("connect") {
            ConnectScreen(client = client, status = status)
        }
        composable("home") {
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
            RaceWheelScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("gamepad") {
            GamepadScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("custom_pad") {
            CustomControllerScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("touchpad") {
            TouchpadScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("camera") {
            CameraStreamScreen(
                client = client,
                onBack = {
                    client.stopCameraStream()
                    returnHome()
                }
            )
        }
        composable("pc_media") {
            PcMediaScreen(
                client = client,
                onBack = {
                    client.stopPcCameraStream()
                    client.stopPcAudioStream()
                    client.stopPhoneMicStream()
                    returnHome()
                }
            )
        }
        composable("screen") {
            RemoteDesktopScreen(
                client = client,
                onBack = {
                    client.stopScreenStream()
                    returnHome()
                }
            )
        }
        composable("files") {
            FileTransferScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("macros") {
            MacroDeckScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("monitor") {
            SystemMonitorScreen(
                client = client,
                onBack = { returnHome() }
            )
        }
        composable("mixer") {
            VolumeMixerScreen(
                client = client,
                onBack = { returnHome() }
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
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Connection lost · reconnecting (${reconnecting.attempt}/5)",
                            style = MaterialTheme.typography.labelLarge,
                            color = VeloColors.Amber
                        )
                        Text(
                            text = "Mouse, keys and gamepad reset",
                            style = MaterialTheme.typography.labelSmall,
                            color = VeloColors.TextSecondary
                        )
                    }
                    Surface(
                        onClick = { client.cancelConnect() },
                        shape = RoundedCornerShape(999.dp),
                        color = VeloColors.Surface,
                        border = BorderStroke(1.dp, VeloColors.BorderStrong)
                    ) {
                        Text(
                            text = "Cancel",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = VeloColors.TextPrimary
                        )
                    }
                }
            }
        }
    }
}

private fun applyScreenMode(
    activity: Activity,
    orientation: Int,
    immersive: Boolean,
    keepScreenOn: Boolean
) {
    if (activity.requestedOrientation != orientation) {
        activity.requestedOrientation = orientation
    }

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
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
    activity.window.decorView.requestApplyInsets()
}
