package chromahub.rhythm.app.shared.presentation.components.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import chromahub.rhythm.app.R
import chromahub.rhythm.app.infrastructure.service.MediaPlaybackService
import chromahub.rhythm.app.shared.presentation.components.icons.Icon
import chromahub.rhythm.app.shared.presentation.components.icons.RhythmIcons
import com.sadr.musicplayer.DlnaRenderer
import com.google.android.gms.cast.CastMediaControlIntent
import kotlinx.coroutines.launch

/** Small rectangular output control that combines Android Cast and local DLNA renderers. */
@Composable
fun NovaOutputButton(modifier: Modifier = Modifier) {
    var showDialog by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f))
            .clickable { showDialog = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = RhythmIcons.Devices.Speaker,
            contentDescription = stringResource(R.string.nova_output_button_desc),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp)
        )
    }
    if (showDialog) {
        NovaOutputDialog(onDismiss = { showDialog = false })
    }
}

@Composable
private fun NovaOutputDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val router = remember(context) { MediaRouter.getInstance(context) }
    val selector = remember(context) {
        MediaRouteSelector.Builder()
            .addControlCategory(MediaControlIntent.CATEGORY_LIVE_AUDIO)
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(
                    context.getString(R.string.cast_receiver_app_id)
                )
            )
            .build()
    }
    val castRoutes = remember { mutableStateListOf<MediaRouter.RouteInfo>() }
    val refreshRoutes: () -> Unit = remember(router, selector) {
        {
            castRoutes.clear()
            castRoutes.addAll(
                router.routes.filter { route ->
                    route.isEnabled && !route.isDefault && route.matchesSelector(selector)
                }
            )
            Unit
        }
    }
    val callback = remember(refreshRoutes) {
        object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
            override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
            override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
        }
    }
    var service by remember { mutableStateOf<MediaPlaybackService?>(null) }
    var dlnaDevices by remember { mutableStateOf<List<DlnaRenderer>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf<String?>(null) }
    var activeDlna by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(router, selector, callback) {
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        refreshRoutes()
        onDispose { router.removeCallback(callback) }
    }
    LaunchedEffect(Unit) {
        service = MediaPlaybackService.instanceForWidgetAndLyricsOnly
        activeDlna = service?.isDlnaOutputActive == true
        val currentService = service
        if (currentService != null) {
            scanning = true
            try {
                dlnaDevices = currentService.discoverDlnaRenderers().filter { it.avTransportType != null && it.avTransportControlUrl != null }
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Device discovery failed"
            } finally {
                scanning = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nova_output_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.nova_output_cast), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                if (castRoutes.isEmpty()) {
                    Text(stringResource(R.string.nova_output_no_cast), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    castRoutes.forEach { route ->
                        Card(
                            onClick = {
                                if (connecting != null) return@Card
                                connecting = "chromecast"
                                scope.launch {
                                    errorMessage = null
                                    try {
                                        if (service?.isDlnaOutputActive == true) {
                                            service?.disconnectDlnaRenderer()
                                            activeDlna = false
                                        }
                                        router.selectRoute(route)
                                        onDismiss()
                                    } catch (failure: Exception) {
                                        errorMessage = failure.message ?: "Could not select audio output"
                                    } finally {
                                        connecting = null
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(RhythmIcons.Devices.Speaker, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(route.name.toString(), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }

                Text(stringResource(R.string.nova_output_dlna), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                when {
                    scanning -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.nova_output_searching), style = MaterialTheme.typography.bodySmall)
                    }
                    dlnaDevices.isEmpty() -> Text(stringResource(R.string.nova_output_no_dlna), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> dlnaDevices.forEach { device ->
                        Card(
                            onClick = {
                                if (connecting != null) return@Card
                                val currentService = service ?: return@Card
                                connecting = device.location
                                scope.launch {
                                    errorMessage = null
                                    try {
                                        currentService.connectDlnaRenderer(device)
                                        activeDlna = true
                                        onDismiss()
                                    } catch (failure: Exception) {
                                        errorMessage = failure.message ?: "Could not connect to renderer"
                                    } finally {
                                        connecting = null
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(RhythmIcons.Devices.Speaker, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(device.friendlyName, style = MaterialTheme.typography.bodyMedium)
                                    Text(stringResource(R.string.nova_output_pcm_desc), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (connecting == device.location) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                }
                if (activeDlna) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                try {
                                    service?.disconnectDlnaRenderer()
                                    activeDlna = false
                                } catch (failure: Exception) {
                                    errorMessage = failure.message
                                }
                            }
                        }
                    ) { Text(stringResource(R.string.nova_output_disconnect)) }
                }
                errorMessage?.let { diagnostic ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(diagnostic, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                onClick = { clipboard.setText(AnnotatedString("Nova AI DLNA diagnostic\n" + diagnostic)) }
                            ) { Text(stringResource(R.string.nova_copy_error)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nova_output_close)) } }
    )
}
