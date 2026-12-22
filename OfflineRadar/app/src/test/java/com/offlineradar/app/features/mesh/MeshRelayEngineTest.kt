package com.offlineradar.app.features.mesh

import com.offlineradar.app.core.model.MeshPacket
import com.offlineradar.app.core.model.MessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshRelayEngineTest {
    private fun packet(id: String = "p1", ttl: Int = 5) = MeshPacket(
        packetId = id,
        originId = "origin",
        originName = "Origin",
        targetPeerId = "target",
        type = MessageType.TEXT,
        body = "hello",
        ttl = ttl
    )

    @Test fun acceptsPacketOnlyOnce() {
        val engine = MeshRelayEngine()
        assertTrue(engine.shouldAccept(packet()))
        assertFalse(engine.shouldAccept(packet()))
    }

    @Test fun rejectsInvalidTtl() {
        val engine = MeshRelayEngine(maxHops = 5)
        assertFalse(engine.shouldAccept(packet(ttl = 0)))
        assertFalse(engine.shouldAccept(packet(id = "too-many", ttl = 6)))
    }

    @Test fun relayDecrementsTtlAndStopsAtOne() {
        val engine = MeshRelayEngine()
        assertEquals(4, engine.prepareForRelay(packet(ttl = 5), "relay")?.ttl)
        assertNull(engine.prepareForRelay(packet(ttl = 1), "relay"))
    }

    @Test fun relayCanBeDisabled() {
        val engine = MeshRelayEngine().apply { relayEnabled = false }
        assertNull(engine.prepareForRelay(packet(), "relay"))
    }
}
