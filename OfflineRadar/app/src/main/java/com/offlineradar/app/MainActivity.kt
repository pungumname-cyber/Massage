package com.offlineradar.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.offlineradar.app.core.model.MessageType
import com.offlineradar.app.core.model.ChatMessage
import com.offlineradar.app.core.model.PeerDevice
import com.offlineradar.app.core.model.SignalLevel
import com.offlineradar.app.core.model.TransferStatus
import com.offlineradar.app.core.network.DeviceReadiness
import com.offlineradar.app.core.network.DeviceReadinessChecker
import com.offlineradar.app.core.service.MeshForegroundService
import com.offlineradar.app.features.audio.VoiceNoteRecorder
import com.offlineradar.app.features.media.MediaCompressor
import com.offlineradar.app.features.sms.OfflineSmsHelper
import com.offlineradar.app.ui.screens.ChatScreen
import com.offlineradar.app.ui.screens.FilesScreen
import com.offlineradar.app.ui.screens.RadarScreen
import com.offlineradar.app.ui.screens.SettingsScreen
import com.offlineradar.app.ui.screens.SmsScreen
import com.offlineradar.app.ui.theme.OfflineRadarTheme
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {

    private lateinit var voiceRecorder: VoiceNoteRecorder

    override fun onDestroy() {
        super.onDestroy()
        if (::voiceRecorder.isInitialized) {
            voiceRecorder.stopPlayback()
            voiceRecorder.stopRecording()
        }
    }

    private companion object {
        const val NO_PEER_ID = "__no_peer__"
    }

    private fun copyUriToCache(uri: android.net.Uri): File? {
        return runCatching {
            val displayName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                ?: "shared_${System.currentTimeMillis()}"
            val safeName = displayName.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "shared_file" }
            val directory = File(filesDir, "media_cache").apply { mkdirs() }
            val destination = File(directory, "${System.currentTimeMillis()}_$safeName")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destination).use { output -> input.copyTo(output) }
            } ?: return null
            destination.takeIf { it.isFile && it.length() > 0L }
        }.getOrNull()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as OfflineRadarApp
        val meshManager = app.meshManager
        val dao = app.database.offlineDao()
        voiceRecorder = VoiceNoteRecorder(this)

        setContent {
            var darkMode by remember { mutableStateOf(false) }
            var selectedTab by remember { mutableIntStateOf(0) }
            var activeChatPeer by remember { mutableStateOf<PeerDevice?>(null) }
            var deviceName by remember { mutableStateOf(meshManager.localDeviceName) }
            var meshRelayEnabled by remember { mutableStateOf(true) }
            var isRecordingVoice by remember { mutableStateOf(false) }
            var missingReadiness by remember { mutableStateOf<DeviceReadiness?>(null) }

            val discoveredPeers by meshManager.discoveredPeers.collectAsState()
            val isScanning by meshManager.isScanning.collectAsState()
            val isHosting by meshManager.isHosting.collectAsState()
            val statusText by meshManager.statusText.collectAsState()
            val lastError by meshManager.lastError.collectAsState()
            var smsStatus by remember { mutableStateOf<String?>(null) }
            val speedMbps by meshManager.transferSpeedMbps.collectAsState()

            // Show only real Nearby Connections discoveries. Never display fabricated demo devices.
            val uiPeers = discoveredPeers
            val selectedPeer = activeChatPeer?.let { selected ->
                uiPeers.firstOrNull { it.endpointId == selected.endpointId }
                    ?: selected.copy(isConnected = false)
            } ?: uiPeers.firstOrNull() ?: PeerDevice(
                    endpointId = NO_PEER_ID,
                    name = "No device nearby",
                    signalLevel = SignalLevel.WEAK,
                    estimatedDistanceMeters = 0,
                    isConnected = false
                )
            val roomMessages by remember(selectedPeer.endpointId) {
                dao.observeMessages(selectedPeer.endpointId).map { entities ->
                    entities.map {
                        ChatMessage(
                            id = it.id,
                            peerId = it.peerId,
                            senderName = it.senderName,
                            isFromMe = it.isFromMe,
                            type = runCatching { MessageType.valueOf(it.type) }.getOrDefault(MessageType.TEXT),
                            textContent = it.textContent,
                            mediaPath = it.mediaPath,
                            fileName = it.fileName,
                            fileSizeBytes = it.fileSizeBytes,
                            durationSeconds = it.durationSeconds,
                            transferProgress = it.transferProgress,
                            transferStatus = runCatching { TransferStatus.valueOf(it.transferStatus) }
                                .getOrDefault(TransferStatus.COMPLETED),
                            timestampMs = it.timestampMs
                        )
                    }
                }
            }.collectAsState(initial = emptyList())

            val smsMessages by remember {
                dao.observeSmsMessages().map { entities ->
                    entities.map {
                        ChatMessage(
                            id = it.id,
                            peerId = it.peerId,
                            senderName = it.senderName,
                            isFromMe = it.isFromMe,
                            type = MessageType.TEXT,
                            textContent = it.textContent,
                            fileName = it.fileName,
                            timestampMs = it.timestampMs
                        )
                    }
                }
            }.collectAsState(initial = emptyList())

            val mediaFiles by remember {
                dao.observeMediaFiles().map { entities ->
                    entities.map {
                        ChatMessage(
                            id = it.id,
                            peerId = it.peerId,
                            senderName = it.senderName,
                            isFromMe = it.isFromMe,
                            type = runCatching { MessageType.valueOf(it.type) }.getOrDefault(MessageType.IMAGE),
                            mediaPath = it.mediaPath,
                            fileName = it.fileName,
                            fileSizeBytes = it.fileSizeBytes,
                            durationSeconds = it.durationSeconds,
                            transferProgress = it.transferProgress,
                            transferStatus = runCatching { TransferStatus.valueOf(it.transferStatus) }
                                .getOrDefault(TransferStatus.COMPLETED),
                            timestampMs = it.timestampMs
                        )
                    }
                }
            }.collectAsState(initial = emptyList())

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                runCatching {
                    val svcIntent = Intent(this, MeshForegroundService::class.java)
                    ContextCompat.startForegroundService(this, svcIntent)
                }
            }

            val mediaPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) {
                    val mime = contentResolver.getType(uri).orEmpty()
                    if (mime.startsWith("video/")) {
                        MediaCompressor.prepareVideoForOfflineTransfer(this, uri)?.let { (file, dur) ->
                            meshManager.sendFileOffline(
                                peerId = selectedPeer.endpointId,
                                file = file,
                                type = MessageType.VIDEO,
                                durationSeconds = dur
                            )
                        }
                    } else if (mime.startsWith("image/")) {
                        MediaCompressor.compressImageOffline(this, uri)?.let { compressed ->
                            meshManager.sendFileOffline(
                                peerId = selectedPeer.endpointId,
                                file = compressed,
                                type = MessageType.IMAGE
                            )
                        }
                    } else {
                        copyUriToCache(uri)?.let { imported ->
                            meshManager.sendFileOffline(
                                peerId = selectedPeer.endpointId,
                                file = imported,
                                type = MessageType.FILE
                            )
                        }
                    }
                }
            }

            LaunchedEffect(Unit) {
                val perms = mutableListOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    perms.add(Manifest.permission.READ_MEDIA_IMAGES)
                    perms.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    perms.add(Manifest.permission.BLUETOOTH_SCAN)
                    perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
                    perms.add(Manifest.permission.BLUETOOTH_CONNECT)
                }
                permissionLauncher.launch(perms.toTypedArray())
            }

            fun verifyReadyAndRun(action: () -> Unit) {
                val readiness = DeviceReadinessChecker.check(this)
                if (!readiness.isAllReady) {
                    missingReadiness = readiness
                    return
                }
                action()
            }

            OfflineRadarTheme(darkTheme = darkMode) {
                missingReadiness?.let { readiness ->
                    val missingItems = buildList {
                        if (!readiness.isLocationEnabled) add("Location (GPS)")
                        if (!readiness.isWifiEnabled) add("Wi-Fi")
                        if (!readiness.isBluetoothEnabled) add("Bluetooth")
                    }
                    val targetAction = when {
                        !readiness.isLocationEnabled -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        !readiness.isWifiEnabled -> Settings.ACTION_WIFI_SETTINGS
                        else -> Settings.ACTION_BLUETOOTH_SETTINGS
                    }
                    AlertDialog(
                        onDismissRequest = { missingReadiness = null },
                        title = { Text("Turn On Required Wireless") },
                        text = {
                            Text("OfflineRadar needs ${missingItems.joinToString(", ")} enabled to scan nearby devices offline.")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                missingReadiness = null
                                runCatching { startActivity(Intent(targetAction)) }
                            }) {
                                Text("Open Settings")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { missingReadiness = null }) {
                                Text("Dismiss")
                            }
                        }
                    )
                }

                Scaffold(
                    modifier = Modifier.safeDrawingPadding(),
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Radar") },
                                label = { Text("Radar") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "Chats") },
                                label = { Text("Chats") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = "Files") },
                                label = { Text("Files") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                icon = { Icon(Icons.Rounded.Sms, contentDescription = "SMS") },
                                label = { Text("SMS") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 4,
                                onClick = { selectedTab = 4 },
                                icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                                label = { Text("Settings") }
                            )
                        }
                    }
                ) { innerPadding ->
                    val contentMod = Modifier.padding(innerPadding)
                    when (selectedTab) {
                        0 -> RadarScreen(
                            peers = uiPeers,
                            isScanning = isScanning,
                            isHosting = isHosting,
                            statusText = statusText,
                            onHostRoom = { verifyReadyAndRun { meshManager.startHostingRoom() } },
                            onJoinRoom = { verifyReadyAndRun { meshManager.startScanning() } },
                            onAutoMesh = { verifyReadyAndRun { meshManager.startMeshBoth() } },
                            lastError = lastError,
                            onConnectClick = { peer ->
                                activeChatPeer = peer
                                if (!peer.endpointId.startsWith("demo_") && !peer.isConnected) {
                                    meshManager.connectToPeer(peer.endpointId)
                                }
                                selectedTab = 1
                            },
                            modifier = contentMod
                        )

                        1 -> ChatScreen(
                            peer = selectedPeer,
                            messages = roomMessages,
                            transferSpeedMbps = speedMbps,
                            isRecordingVoice = isRecordingVoice,
                            onBack = { selectedTab = 0 },
                            onSendText = { text ->
                                if (selectedPeer.endpointId != NO_PEER_ID) {
                                    meshManager.sendTextMessage(selectedPeer.endpointId, text)
                                    if (!selectedPeer.isConnected) {
                                        Toast.makeText(this, "Queued offline — will auto-send when reconnected", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(this, "Select or connect a nearby device first", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onPickMedia = {
                                if (selectedPeer.endpointId != NO_PEER_ID) {
                                    mediaPickerLauncher.launch("*/*")
                                } else {
                                    Toast.makeText(this, "Select or connect a nearby device first", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onToggleVoiceRecord = {
                                if (selectedPeer.endpointId == NO_PEER_ID) {
                                    Toast.makeText(this, "Select or connect a nearby device first", Toast.LENGTH_SHORT).show()
                                } else if (!isRecordingVoice) {
                                    isRecordingVoice = voiceRecorder.startRecording() != null
                                } else {
                                    isRecordingVoice = false
                                    voiceRecorder.stopRecording()?.let { (file, duration) ->
                                        meshManager.sendFileOffline(
                                            peerId = selectedPeer.endpointId,
                                            file = file,
                                            type = MessageType.VOICE_NOTE,
                                            durationSeconds = duration
                                        )
                                        if (!selectedPeer.isConnected) {
                                            Toast.makeText(this, "Voice note queued — will auto-send on reconnect", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            onPlayVoiceNote = { path -> voiceRecorder.playVoiceNote(path) },
                            modifier = contentMod
                        )

                        2 -> FilesScreen(mediaFiles = mediaFiles, modifier = contentMod)

                        3 -> SmsScreen(
                            smsMessages = smsMessages,
                            lastStatus = smsStatus,
                            onSendDirectSms = { phone, body ->
                                if (!OfflineSmsHelper.hasSendPermission(this)) {
                                    permissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.SEND_SMS,
                                            Manifest.permission.RECEIVE_SMS
                                        )
                                    )
                                    smsStatus = "Allow SMS permissions, then tap Send SMS again"
                                } else {
                                    val res = OfflineSmsHelper.sendSmsOffline(this, phone, body, app.database)
                                    smsStatus = res.getOrElse { "Error: ${it.localizedMessage}" }
                                }
                            },
                            onOpenMessagesApp = { phone, body ->
                                runCatching { OfflineSmsHelper.openDefaultSmsApp(this, phone, body) }
                                    .onFailure { smsStatus = "Could not open Messages app" }
                            },
                            modifier = contentMod
                        )

                        4 -> SettingsScreen(
                            deviceName = deviceName,
                            darkMode = darkMode,
                            meshRelayEnabled = meshRelayEnabled,
                            onDeviceNameChange = {
                                deviceName = it
                                meshManager.localDeviceName = it
                            },
                            onDarkModeToggle = { darkMode = it },
                            onMeshRelayToggle = {
                                meshRelayEnabled = it
                                meshManager.relayEngine.relayEnabled = it
                            },
                            modifier = contentMod
                        )
                    }
                }
            }
        }
    }
}
