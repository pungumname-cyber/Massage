package com.offlineradar.app.core.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.gson.Gson
import com.offlineradar.app.core.database.ChatMessageEntity
import com.offlineradar.app.core.database.OfflineRadarDatabase
import com.offlineradar.app.core.database.PeerEntity
import com.offlineradar.app.core.model.FileMetaHeader
import com.offlineradar.app.core.model.MeshPacket
import com.offlineradar.app.core.model.MessageType
import com.offlineradar.app.core.model.PeerDevice
import com.offlineradar.app.core.model.SignalLevel
import com.offlineradar.app.core.model.TransferStatus
import com.offlineradar.app.features.mesh.MeshRelayEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Core 100% offline peer-to-peer engine using Google Nearby Connections (P2P_CLUSTER).
 * Includes automatic Retry Queue flushing when a peer reconnects after signal drop.
 */
class NearbyMeshManager(
    private val context: Context,
    private val database: OfflineRadarDatabase,
    var localDeviceName: String
) {
    private val connectionsClient = Nearby.getConnectionsClient(context)
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val relayEngine = MeshRelayEngine(maxHops = 5)

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isHosting = MutableStateFlow(false)
    val isHosting: StateFlow<Boolean> = _isHosting.asStateFlow()

    private val _statusText = MutableStateFlow("Ready Offline")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _transferSpeedMbps = MutableStateFlow(0f)
    val transferSpeedMbps: StateFlow<Float> = _transferSpeedMbps.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val discoveredPeers: StateFlow<List<PeerDevice>> = _discoveredPeers.asStateFlow()

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    private val payloadStartTimes = ConcurrentHashMap<Long, Long>()
    private val outgoingPayloadMessages = ConcurrentHashMap<Long, String>()
    private val outgoingPayloadPeers = ConcurrentHashMap<Long, String>()
    private val incomingFilePayloads = ConcurrentHashMap<Long, Pair<String, Payload>>()
    private val incomingFileHeaders = ConcurrentHashMap<Long, FileMetaHeader>()

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val peer = PeerDevice(
                endpointId = endpointId,
                name = info.endpointName,
                // Nearby Connections does not expose a reliable RSSI/distance estimate.
                signalLevel = SignalLevel.UNKNOWN,
                estimatedDistanceMeters = 0,
                isConnected = _connectedPeerIds.value.contains(endpointId)
            )
            val updated = _discoveredPeers.value.filterNot { it.endpointId == endpointId } + peer
            _discoveredPeers.value = updated
            scope.launch {
                database.offlineDao().upsertPeer(
                    PeerEntity(
                        endpointId = peer.endpointId,
                        name = peer.name,
                        signalBars = peer.signalLevel.bars,
                        estimatedDistanceMeters = peer.estimatedDistanceMeters,
                        lastSeenMs = System.currentTimeMillis()
                    )
                )
            }
        }

        override fun onEndpointLost(endpointId: String) {
            // A peer can stop advertising after connecting; keep active connections visible.
            if (!_connectedPeerIds.value.contains(endpointId)) {
                _discoveredPeers.value = _discoveredPeers.value.filterNot { it.endpointId == endpointId }
            }
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            connectionsClient.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            when (result.status.statusCode) {
                ConnectionsStatusCodes.STATUS_OK -> {
                    _connectedPeerIds.value = _connectedPeerIds.value + endpointId
                    _discoveredPeers.value = _discoveredPeers.value.map {
                        if (it.endpointId == endpointId) it.copy(isConnected = true) else it
                    }
                    _statusText.value = "Offline Mesh Connected"
                    flushPendingRetryQueue(endpointId)
                }
                else -> {
                    _statusText.value = "Connection declined or failed"
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            outgoingPayloadPeers.entries.filter { it.value == endpointId }.forEach { entry ->
                val payloadId = entry.key
                outgoingPayloadMessages.remove(payloadId)?.let { messageId ->
                    scope.launch {
                        database.offlineDao().updateTransferProgress(
                            messageId, 0, TransferStatus.PAUSED_RESUME_READY.name
                        )
                    }
                }
                outgoingPayloadPeers.remove(payloadId)
                payloadStartTimes.remove(payloadId)
            }
            incomingFilePayloads.entries.filter { it.value.first == endpointId }.forEach { entry ->
                incomingFilePayloads.remove(entry.key)
                incomingFileHeaders.remove(entry.key)
                payloadStartTimes.remove(entry.key)
            }
            _connectedPeerIds.value = _connectedPeerIds.value - endpointId
            _discoveredPeers.value = _discoveredPeers.value.map {
                if (it.endpointId == endpointId) it.copy(isConnected = false) else it
            }
            if (_connectedPeerIds.value.isEmpty()) {
                _statusText.value = "Offline Mesh Active"
            }
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val json = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                    if (json.startsWith(FILE_META_PREFIX)) {
                        runCatching {
                            val header = gson.fromJson(json.removePrefix(FILE_META_PREFIX), FileMetaHeader::class.java)
                            incomingFileHeaders[header.payloadId] = header
                        }
                    } else {
                        handleIncomingPacket(endpointId, json)
                    }
                }
                Payload.Type.FILE -> {
                    payloadStartTimes[payload.id] = System.currentTimeMillis()
                    incomingFilePayloads[payload.id] = endpointId to payload
                }
                else -> Unit
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val start = payloadStartTimes[update.payloadId] ?: return
            if (update.totalBytes > 0L && update.bytesTransferred > 0L) {
                val elapsedSec = ((System.currentTimeMillis() - start) / 1000f).coerceAtLeast(0.1f)
                val mb = update.bytesTransferred / (1024f * 1024f)
                _transferSpeedMbps.value = mb / elapsedSec
            }
            val outgoingMessageId = outgoingPayloadMessages[update.payloadId]
            if (outgoingMessageId != null && update.totalBytes > 0L) {
                val progress = ((update.bytesTransferred * 100L) / update.totalBytes).toInt().coerceIn(0, 100)
                scope.launch {
                    database.offlineDao().updateTransferProgress(
                        outgoingMessageId,
                        progress,
                        if (update.status == PayloadTransferUpdate.Status.SUCCESS) TransferStatus.COMPLETED.name
                        else if (update.status == PayloadTransferUpdate.Status.FAILURE) TransferStatus.PAUSED_RESUME_READY.name
                        else TransferStatus.SENDING.name
                    )
                }
            }
            if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
                outgoingPayloadMessages.remove(update.payloadId)
                outgoingPayloadPeers.remove(update.payloadId)
                outgoingMessageId?.let { id ->
                    scope.launch {
                        database.offlineDao().updateTransferProgress(id, 100, TransferStatus.COMPLETED.name)
                    }
                }
                incomingFilePayloads.remove(update.payloadId)?.let { (fromEndpoint, receivedPayload) ->
                    val temporaryFile = runCatching { receivedPayload.asFile()?.asJavaFile() }.getOrNull()
                    if (temporaryFile != null) persistIncomingFile(fromEndpoint, update.payloadId, temporaryFile)
                    else _statusText.value = "Received file could not be opened"
                }
                payloadStartTimes.remove(update.payloadId)
            } else if (update.status == PayloadTransferUpdate.Status.FAILURE) {
                outgoingPayloadMessages.remove(update.payloadId)
                outgoingPayloadPeers.remove(update.payloadId)
                incomingFilePayloads.remove(update.payloadId)
                payloadStartTimes.remove(update.payloadId)
                outgoingMessageId?.let { id ->
                    scope.launch {
                        database.offlineDao().updateTransferProgress(
                            id, 0, TransferStatus.PAUSED_RESUME_READY.name
                        )
                    }
                }
            }
        }
    }

    /**
     * Automatically sends any messages/files saved as PENDING while offline
     * as soon as the peer reconnects.
     */
    private fun flushPendingRetryQueue(peerId: String) {
        scope.launch {
            val pendingList = database.offlineDao().getPendingMessagesForPeer(peerId)
            pendingList.forEach { entity ->
                val type = runCatching { MessageType.valueOf(entity.type) }.getOrDefault(MessageType.TEXT)
                if (type == MessageType.TEXT && entity.textContent.isNotEmpty()) {
                    val packet = MeshPacket(
                        packetId = entity.id,
                        originId = localDeviceName,
                        originName = localDeviceName,
                        targetPeerId = peerId,
                        type = MessageType.TEXT,
                        body = entity.textContent,
                        ttl = 5
                    )
                    val payload = Payload.fromBytes(gson.toJson(packet).toByteArray(Charsets.UTF_8))
                    payloadStartTimes[payload.id] = System.currentTimeMillis()
                    outgoingPayloadMessages[payload.id] = entity.id
                    outgoingPayloadPeers[payload.id] = peerId
                    database.offlineDao().updateTransferProgress(entity.id, 0, TransferStatus.SENDING.name)
                    connectionsClient.sendPayload(peerId, payload).addOnFailureListener {
                        outgoingPayloadMessages.remove(payload.id)
                        outgoingPayloadPeers.remove(payload.id)
                        payloadStartTimes.remove(payload.id)
                        scope.launch {
                            database.offlineDao().updateTransferProgress(
                                entity.id, 0, TransferStatus.PENDING.name
                            )
                        }
                    }
                } else if (entity.mediaPath != null) {
                    val file = File(entity.mediaPath)
                    if (file.exists()) {
                        val filePayload = Payload.fromFile(file)
                        sendFileMetaHeader(peerId, filePayload.id, file, type, entity.durationSeconds)
                        payloadStartTimes[filePayload.id] = System.currentTimeMillis()
                        outgoingPayloadMessages[filePayload.id] = entity.id
                        outgoingPayloadPeers[filePayload.id] = peerId
                        database.offlineDao().updateTransferProgress(entity.id, 0, TransferStatus.SENDING.name)
                        connectionsClient.sendPayload(peerId, filePayload).addOnFailureListener {
                            outgoingPayloadMessages.remove(filePayload.id)
                            outgoingPayloadPeers.remove(filePayload.id)
                            payloadStartTimes.remove(filePayload.id)
                            scope.launch {
                                database.offlineDao().updateTransferProgress(
                                    entity.id, 0, TransferStatus.PAUSED_RESUME_READY.name
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handleIncomingPacket(fromEndpointId: String, rawJson: String) {
        val packet = try {
            gson.fromJson(rawJson, MeshPacket::class.java)
        } catch (_: Exception) {
            return
        }
        if (!relayEngine.shouldAccept(packet)) return

        scope.launch {
            database.offlineDao().upsertMessage(
                ChatMessageEntity(
                    id = packet.packetId,
                    peerId = fromEndpointId,
                    senderName = packet.originName,
                    isFromMe = false,
                    type = packet.type.name,
                    textContent = packet.body,
                    mediaPath = null,
                    fileName = null,
                    fileSizeBytes = 0L,
                    durationSeconds = 0,
                    transferProgress = 100,
                    transferStatus = TransferStatus.COMPLETED.name,
                    timestampMs = packet.timestampMs
                )
            )
        }

        // Safe multi-hop relay to other connected peers (max 5 hops, excludes sender)
        val relayed = relayEngine.prepareForRelay(packet, localDeviceName) ?: return
        val relayPayload = Payload.fromBytes(gson.toJson(relayed).toByteArray(Charsets.UTF_8))
        _connectedPeerIds.value
            .filter { it != fromEndpointId }
            .forEach { target ->
                connectionsClient.sendPayload(target, relayPayload)
            }
    }

    fun missingRuntimePermissions(): List<String> {
        val missing = mutableListOf<String>()
        fun check(perm: String, label: String) {
            if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(label)
            }
        }
        check(Manifest.permission.ACCESS_FINE_LOCATION, "Location")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            check(Manifest.permission.NEARBY_WIFI_DEVICES, "Nearby Wi-Fi")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            check(Manifest.permission.BLUETOOTH_SCAN, "BT Scan")
            check(Manifest.permission.BLUETOOTH_ADVERTISE, "BT Advertise")
            check(Manifest.permission.BLUETOOTH_CONNECT, "BT Connect")
        }
        return missing
    }

    private fun describeError(prefix: String, error: Exception): String {
        val code = if (error is ApiException) {
            "${error.statusCode} (${ConnectionsStatusCodes.getStatusCodeString(error.statusCode)})"
        } else {
            error.localizedMessage ?: error.javaClass.simpleName
        }
        return "$prefix: $code"
    }

    /**
     * Best mode for 2 phones: runs BOTH Advertising AND Discovery at the same time
     * so both phones see each other automatically regardless of which button was pressed.
     */
    fun startMeshBoth() {
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            val msg = "Missing permissions: ${missing.joinToString(", ")}"
            _lastError.value = msg
            _statusText.value = msg
            return
        }
        _lastError.value = null
        connectionsClient.stopAdvertising()
        connectionsClient.stopDiscovery()
        _isHosting.value = false
        _isScanning.value = false

        val advOptions = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startAdvertising(
            localDeviceName,
            SERVICE_ID,
            connectionLifecycleCallback,
            advOptions
        ).addOnSuccessListener {
            _isHosting.value = true
            updateCombinedStatus()
        }.addOnFailureListener { e ->
            _isHosting.value = false
            val err = describeError("Host failed", e)
            _lastError.value = err
            _statusText.value = err
        }

        val discOptions = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startDiscovery(
            SERVICE_ID,
            endpointDiscoveryCallback,
            discOptions
        ).addOnSuccessListener {
            _isScanning.value = true
            updateCombinedStatus()
        }.addOnFailureListener { e ->
            _isScanning.value = false
            val err = describeError("Scan failed", e)
            _lastError.value = err
            _statusText.value = err
        }
    }

    private fun updateCombinedStatus() {
        _statusText.value = when {
            _connectedPeerIds.value.isNotEmpty() -> "Offline Mesh Connected (${_connectedPeerIds.value.size})"
            _isHosting.value && _isScanning.value -> "Offline Mesh Active (Auto)"
            _isHosting.value -> "Hosting Offline Room"
            _isScanning.value -> "Scanning Nearby Devices…"
            else -> "Ready Offline"
        }
    }

    fun startHostingRoom() {
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            val msg = "Missing permissions: ${missing.joinToString(", ")}"
            _lastError.value = msg
            _statusText.value = msg
            return
        }
        _lastError.value = null
        connectionsClient.stopDiscovery()
        connectionsClient.stopAdvertising()
        _isScanning.value = false
        _isHosting.value = false
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startAdvertising(
            localDeviceName,
            SERVICE_ID,
            connectionLifecycleCallback,
            options
        ).addOnSuccessListener {
            _isHosting.value = true
            updateCombinedStatus()
        }.addOnFailureListener { e ->
            _isHosting.value = false
            val err = describeError("Host failed", e)
            _lastError.value = err
            _statusText.value = err
        }
    }

    fun startScanning() {
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            val msg = "Missing permissions: ${missing.joinToString(", ")}"
            _lastError.value = msg
            _statusText.value = msg
            return
        }
        _lastError.value = null
        connectionsClient.stopAdvertising()
        connectionsClient.stopDiscovery()
        _isHosting.value = false
        _isScanning.value = false
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startDiscovery(
            SERVICE_ID,
            endpointDiscoveryCallback,
            options
        ).addOnSuccessListener {
            _isScanning.value = true
            updateCombinedStatus()
        }.addOnFailureListener { e ->
            _isScanning.value = false
            val err = describeError("Scan failed", e)
            _lastError.value = err
            _statusText.value = err
        }
    }

    fun connectToPeer(endpointId: String) {
        connectionsClient.requestConnection(
            localDeviceName,
            endpointId,
            connectionLifecycleCallback
        ).addOnSuccessListener {
            _statusText.value = "Connecting…"
        }.addOnFailureListener { e ->
            val err = describeError("Connect failed", e)
            _lastError.value = err
            _statusText.value = err
        }
    }

    fun stopAll() {
        connectionsClient.stopAdvertising()
        connectionsClient.stopDiscovery()
        connectionsClient.stopAllEndpoints()
        _connectedPeerIds.value = emptySet()
        _discoveredPeers.value = _discoveredPeers.value.map { it.copy(isConnected = false) }
        _isHosting.value = false
        _isScanning.value = false
        payloadStartTimes.clear()
        outgoingPayloadMessages.clear()
        outgoingPayloadPeers.clear()
        incomingFilePayloads.clear()
        incomingFileHeaders.clear()
        _transferSpeedMbps.value = 0f
        _statusText.value = "Stopped"
    }

    fun sendTextMessage(peerId: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        val isOnlinePeer = _connectedPeerIds.value.contains(peerId)
        val packet = MeshPacket(
            packetId = UUID.randomUUID().toString(),
            originId = localDeviceName,
            originName = localDeviceName,
            targetPeerId = peerId,
            type = MessageType.TEXT,
            body = clean,
            ttl = 5
        )
        relayEngine.shouldAccept(packet)

        // Save as PENDING when peer isn't currently connected so retry queue sends it automatically later
        scope.launch {
            database.offlineDao().upsertMessage(
                ChatMessageEntity(
                    id = packet.packetId,
                    peerId = peerId,
                    senderName = localDeviceName,
                    isFromMe = true,
                    type = MessageType.TEXT.name,
                    textContent = clean,
                    mediaPath = null,
                    fileName = null,
                    fileSizeBytes = 0L,
                    durationSeconds = 0,
                    transferProgress = 0,
                    transferStatus = if (isOnlinePeer) TransferStatus.SENDING.name else TransferStatus.PENDING.name,
                    timestampMs = packet.timestampMs
                )
            )
        }

        if (isOnlinePeer) {
            val payload = Payload.fromBytes(gson.toJson(packet).toByteArray(Charsets.UTF_8))
            payloadStartTimes[payload.id] = System.currentTimeMillis()
            outgoingPayloadMessages[payload.id] = packet.packetId
            outgoingPayloadPeers[payload.id] = peerId
            connectionsClient.sendPayload(peerId, payload).addOnFailureListener {
                outgoingPayloadMessages.remove(payload.id)
                outgoingPayloadPeers.remove(payload.id)
                payloadStartTimes.remove(payload.id)
                scope.launch {
                    database.offlineDao().updateTransferProgress(
                        packet.packetId, 0, TransferStatus.PENDING.name
                    )
                }
            }
        }
    }

    fun sendFileOffline(
        peerId: String,
        file: File,
        type: MessageType,
        durationSeconds: Int = 0
    ) {
        if (!file.isFile || !file.canRead()) {
            _statusText.value = "File is missing or cannot be read"
            return
        }
        val isOnlinePeer = _connectedPeerIds.value.contains(peerId)
        val msgId = UUID.randomUUID().toString()
        scope.launch {
            database.offlineDao().upsertMessage(
                ChatMessageEntity(
                    id = msgId,
                    peerId = peerId,
                    senderName = localDeviceName,
                    isFromMe = true,
                    type = type.name,
                    textContent = "",
                    mediaPath = file.absolutePath,
                    fileName = file.name,
                    fileSizeBytes = file.length(),
                    durationSeconds = durationSeconds,
                    transferProgress = 0,
                    transferStatus = if (isOnlinePeer) {
                        TransferStatus.SENDING.name
                    } else {
                        TransferStatus.PAUSED_RESUME_READY.name
                    },
                    timestampMs = System.currentTimeMillis()
                )
            )
        }

        if (isOnlinePeer && file.exists()) {
            val filePayload = Payload.fromFile(file)
            sendFileMetaHeader(peerId, filePayload.id, file, type, durationSeconds)
            payloadStartTimes[filePayload.id] = System.currentTimeMillis()
            outgoingPayloadMessages[filePayload.id] = msgId
            outgoingPayloadPeers[filePayload.id] = peerId
            connectionsClient.sendPayload(peerId, filePayload).addOnFailureListener {
                outgoingPayloadMessages.remove(filePayload.id)
                outgoingPayloadPeers.remove(filePayload.id)
                payloadStartTimes.remove(filePayload.id)
                scope.launch {
                    database.offlineDao().updateTransferProgress(
                        msgId, 0, TransferStatus.PAUSED_RESUME_READY.name
                    )
                }
            }
        }
    }

    private fun persistIncomingFile(fromEndpointId: String, payloadId: Long, source: File) {
        scope.launch {
            runCatching {
                if (!source.isFile || !source.canRead()) return@runCatching
                val directory = File(context.filesDir, "received_media").apply { mkdirs() }
                val meta = incomingFileHeaders.remove(payloadId)
                val originalName = (meta?.fileName ?: source.name).ifBlank { "received_$payloadId" }
                val safeName = originalName.substringAfterLast('/').substringAfterLast('\\')
                    .replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "received_$payloadId" }
                val destination = File(directory, "${payloadId}_$safeName")
                source.copyTo(destination, overwrite = true)
                val extension = destination.extension.lowercase()
                val type = meta?.messageType ?: when (extension) {
                    "jpg", "jpeg", "png", "webp", "gif", "heic" -> MessageType.IMAGE
                    "mp4", "mkv", "mov", "webm" -> MessageType.VIDEO
                    "m4a", "aac", "3gp", "ogg", "opus", "wav" -> MessageType.VOICE_NOTE
                    else -> MessageType.FILE
                }
                val peerName = _discoveredPeers.value.firstOrNull { it.endpointId == fromEndpointId }?.name
                    ?: "Nearby device"
                database.offlineDao().upsertMessage(
                    ChatMessageEntity(
                        id = "incoming_$payloadId",
                        peerId = fromEndpointId,
                        senderName = peerName,
                        isFromMe = false,
                        type = type.name,
                        textContent = "",
                        mediaPath = destination.absolutePath,
                        fileName = safeName,
                        fileSizeBytes = destination.length(),
                        durationSeconds = meta?.durationSeconds ?: 0,
                        transferProgress = 100,
                        transferStatus = TransferStatus.COMPLETED.name,
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }.onFailure {
                _statusText.value = "Could not save received file"
            }
        }
    }

    private fun sendFileMetaHeader(
        peerId: String,
        payloadId: Long,
        file: File,
        type: MessageType,
        durationSeconds: Int
    ) {
        val header = FileMetaHeader(
            payloadId = payloadId,
            fileName = file.name,
            messageType = type,
            durationSeconds = durationSeconds,
            fileSizeBytes = file.length()
        )
        val raw = FILE_META_PREFIX + gson.toJson(header)
        connectionsClient.sendPayload(peerId, Payload.fromBytes(raw.toByteArray(Charsets.UTF_8)))
    }

    companion object {
        const val SERVICE_ID = "com.offlineradar.mesh.v1"
        private const val FILE_META_PREFIX = "__OR_FILE_META__:"
    }
}
