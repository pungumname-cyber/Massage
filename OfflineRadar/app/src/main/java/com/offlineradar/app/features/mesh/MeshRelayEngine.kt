package com.offlineradar.app.features.mesh

import com.offlineradar.app.core.model.MeshPacket
import java.util.Collections

/**
 * Prevents infinite broadcast loops in multi-hop offline mesh networks.
 * Tracks seen packetIds (LRU cache) and enforces maxHops (default 5 hops).
 */
class MeshRelayEngine(
    private val maxCacheSize: Int = 1000,
    val maxHops: Int = 5
) {
    var relayEnabled: Boolean = true

    private val seenPacketIds: MutableSet<String> = Collections.newSetFromMap(
        object : LinkedHashMap<String, Boolean>(maxCacheSize, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                return size > maxCacheSize
            }
        }
    )

    @Synchronized
    fun shouldAccept(packet: MeshPacket): Boolean {
        if (packet.ttl <= 0 || packet.ttl > maxHops) return false
        if (seenPacketIds.contains(packet.packetId)) return false
        seenPacketIds.add(packet.packetId)
        return true
    }

    @Synchronized
    fun prepareForRelay(packet: MeshPacket, localDeviceId: String): MeshPacket? {
        if (!relayEnabled) return null
        if (packet.ttl <= 1) return null
        if (packet.targetPeerId == localDeviceId) return null
        return packet.copy(ttl = packet.ttl - 1)
    }
}
