package com.offlineradar.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offlineradar.app.R
import com.offlineradar.app.core.model.PeerDevice
import com.offlineradar.app.core.model.SignalLevel
import com.offlineradar.app.ui.theme.ElectricCyan
import com.offlineradar.app.ui.theme.StatusConnectedGreen
import com.offlineradar.app.ui.theme.StatusScanningAmber
import com.offlineradar.app.ui.theme.StatusWeakRed
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun RadarScreen(
    peers: List<PeerDevice>,
    isScanning: Boolean,
    isHosting: Boolean,
    statusText: String,
    onHostRoom: () -> Unit,
    onJoinRoom: () -> Unit,
    onAutoMesh: () -> Unit = onHostRoom,
    lastError: String? = null,
    onConnectClick: (PeerDevice) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        // Top Header with actual OfflineRadar Logo + Active Wireless Badges
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(id = R.drawable.ic_offline_radar_logo),
                    contentDescription = "OfflineRadar Logo",
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "OfflineRadar",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WirelessStatusChip(
                    icon = Icons.Rounded.Wifi,
                    active = isScanning || isHosting
                )
                WirelessStatusChip(
                    icon = Icons.Rounded.Bluetooth,
                    active = isScanning || isHosting
                )
            }
        }

        // Offline Mesh Active Status Pill
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (isScanning || isHosting) {
                    StatusConnectedGreen.copy(alpha = 0.14f)
                } else {
                    StatusScanningAmber.copy(alpha = 0.14f)
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isScanning || isHosting) StatusConnectedGreen else StatusScanningAmber)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isScanning || isHosting) StatusConnectedGreen else StatusScanningAmber
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Animated Scanning Radar View
        RadarAnimation(
            peers = peers,
            isScanning = isScanning || isHosting,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        )

        Text(
            text = if (isScanning || isHosting) "Scanning for nearby devices…" else "Tap Host or Join to scan offline",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Detected Nearby (Wi-Fi Direct / Mesh)",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Nearby Devices List (Responsive weight fills remaining space cleanly)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            items(peers, key = { it.endpointId }) { peer ->
                PeerRowCard(peer = peer, onConnectClick = { onConnectClick(peer) })
            }
        }

        if (!lastError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StatusWeakRed.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Text(
                    text = lastError,
                    color = StatusWeakRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        // Primary Auto-Mesh button (Runs Host + Join simultaneously for effortless pairing)
        Button(
            onClick = onAutoMesh,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(bottom = 2.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = StatusConnectedGreen)
        ) {
            Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Start Auto-Mesh (Both Phones)", fontWeight = FontWeight.SemiBold)
        }

        // Bottom Action Buttons (Minimum 48dp touch height for thumb comfort)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onHostRoom,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Rounded.CellTower, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Host Room", fontWeight = FontWeight.SemiBold)
            }

            OutlinedButton(
                onClick = onJoinRoom,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Join Room", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun WirelessStatusChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean
) {
    Surface(
        shape = CircleShape,
        color = if (active) ElectricCyan.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.size(36.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun RadarAnimation(
    peers: List<PeerDevice>,
    isScanning: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "radar")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepAngle"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(200.dp)) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)

            // Concentric radar rings
            listOf(1f, 0.72f, 0.44f).forEach { factor ->
                drawCircle(
                    color = ElectricCyan.copy(alpha = if (factor == 1f) 0.25f else 0.18f),
                    radius = radius * factor,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Crosshair lines
            drawLine(
                color = ElectricCyan.copy(alpha = 0.15f),
                start = Offset(center.x, 0f),
                end = Offset(center.x, size.height),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = ElectricCyan.copy(alpha = 0.15f),
                start = Offset(0f, center.y),
                end = Offset(size.width, center.y),
                strokeWidth = 1.dp.toPx()
            )

            // Sweep beam when scanning
            if (isScanning) {
                rotate(degrees = angle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.18f to ElectricCyan.copy(alpha = 0.35f),
                            0.20f to ElectricCyan.copy(alpha = 0.75f),
                            0.21f to Color.Transparent
                        ),
                        startAngle = -72f,
                        sweepAngle = 72f,
                        useCenter = true
                    )
                }
            }

            // Peer dots on radar
            peers.take(5).forEachIndexed { idx, peer ->
                val deg = (idx * 75 + 30).toDouble()
                val rad = Math.toRadians(deg)
                val distFactor = when (peer.signalLevel) {
                    SignalLevel.STRONG -> 0.45f
                    SignalLevel.MEDIUM -> 0.72f
                    SignalLevel.WEAK -> 0.90f
                    SignalLevel.UNKNOWN -> 0.65f
                }
                val px = center.x + (radius * distFactor * cos(rad)).toFloat()
                val py = center.y + (radius * distFactor * sin(rad)).toFloat()
                drawCircle(
                    color = when (peer.signalLevel) {
                        SignalLevel.STRONG -> StatusConnectedGreen
                        SignalLevel.MEDIUM -> StatusScanningAmber
                        SignalLevel.WEAK -> StatusWeakRed
                        SignalLevel.UNKNOWN -> ElectricCyan
                    },
                    radius = 7.dp.toPx(),
                    center = Offset(px, py)
                )
            }
        }

        // Center device emblem
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 4.dp,
            modifier = Modifier.size(54.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Smartphone,
                    contentDescription = "Your Phone",
                    tint = ElectricCyan,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

@Composable
private fun PeerRowCard(
    peer: PeerDevice,
    onConnectClick: () -> Unit
) {
    val signalColor = when (peer.signalLevel) {
        SignalLevel.STRONG -> StatusConnectedGreen
        SignalLevel.MEDIUM -> StatusScanningAmber
        SignalLevel.WEAK -> StatusWeakRed
        SignalLevel.UNKNOWN -> ElectricCyan
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onConnectClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (peer.isLaptop) Icons.Rounded.Laptop else Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (peer.estimatedDistanceMeters > 0) {
                        "${peer.signalLevel.label} (${peer.estimatedDistanceMeters}m)"
                    } else {
                        "Nearby device • distance unavailable"
                    },
                    fontSize = 12.sp,
                    color = signalColor,
                    fontWeight = FontWeight.Medium
                )
            }

            Button(
                onClick = onConnectClick,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (peer.isConnected) StatusConnectedGreen else MaterialTheme.colorScheme.primary
                )
            ) {
                Text(
                    text = if (peer.isConnected) "Chat" else "Connect",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
