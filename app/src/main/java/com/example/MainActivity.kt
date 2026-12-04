package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.AccessKeyRepository
import com.example.data.KeySessionState
import com.example.overlay.FloatingOverlayService
import com.example.ui.AccessViewModel
import com.example.ui.KeyGateScreen
import com.example.ui.KeyRevokedScreen
import com.example.ui.MainDashboardScreen
import com.example.ui.theme.RedeemLensTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RedeemLensTheme {
                RedeemLensAppRoot(
                    onCloseApp = {
                        stopService(Intent(this, FloatingOverlayService::class.java))
                        finishAndRemoveTask()
                    }
                )
            }
        }
    }
}

@Composable
fun RedeemLensAppRoot(onCloseApp: () -> Unit) {
    val context = LocalContext.current

    val viewModel: AccessViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                AccessViewModel(repository = AccessKeyRepository(app))
            }
        }
    )

    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val keyError by viewModel.keyError.collectAsStateWithLifecycle()
    val isSubmittingKey by viewModel.isSubmittingKey.collectAsStateWithLifecycle()

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        startOverlayServiceAction(context, action = null)
    }

    fun ensureOverlayAndRun(action: String?) {
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED &&
            action == null
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startOverlayServiceAction(context, action)
    }

    when (val state = sessionState) {
        KeySessionState.Checking -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }

        KeySessionState.Locked -> {
            KeyGateScreen(
                isSubmitting = isSubmittingKey,
                errorMessage = keyError,
                onSubmitKey = { viewModel.submitAccessKey(it) }
            )
        }

        is KeySessionState.RevokedOrExpired -> {
            LaunchedEffect(state.reason) {
                context.stopService(Intent(context, FloatingOverlayService::class.java))
                delay(2400L)
                onCloseApp()
            }
            KeyRevokedScreen(
                reason = state.reason,
                onCloseApp = onCloseApp,
                onEnterDifferentKey = { viewModel.switchKey() }
            )
        }

        is KeySessionState.UnlockedAdmin,
        is KeySessionState.UnlockedMember -> {
            MainDashboardScreen(
                viewModel = viewModel,
                sessionState = state,
                hasOverlayPermission = hasOverlayPermission,
                onRequestOverlayPermission = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                },
                onStartOverlayBubble = { ensureOverlayAndRun(null) },
                onStopOverlayBubble = {
                    context.stopService(Intent(context, FloatingOverlayService::class.java))
                },
                onSelectWatchArea = {
                    ensureOverlayAndRun(FloatingOverlayService.ACTION_OPEN_AREA_SELECTOR)
                },
                onClearWatchArea = {
                    ensureOverlayAndRun(FloatingOverlayService.ACTION_CLEAR_AREA)
                },
                onOpenFloatingWeb = {
                    ensureOverlayAndRun(FloatingOverlayService.ACTION_SHOW_WEB_WINDOW)
                },
                onSwitchKey = {
                    context.stopService(Intent(context, FloatingOverlayService::class.java))
                    viewModel.switchKey()
                }
            )
        }
    }
}

private fun startOverlayServiceAction(context: Context, action: String?) {
    val intent = Intent(context, FloatingOverlayService::class.java).apply {
        if (action != null) this.action = action
    }
    ContextCompat.startForegroundService(context, intent)
}
