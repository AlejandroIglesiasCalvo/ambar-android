package dev.ambar.widgets.accessories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccessoryLogicTest {
    @Test
    fun batteryCharacteristicIsOneUnsignedPercentByte() {
        assertEquals(0, AccessoryLogic.batteryPercent(byteArrayOf(0)))
        assertEquals(50, AccessoryLogic.batteryPercent(byteArrayOf(50)))
        assertEquals(100, AccessoryLogic.batteryPercent(byteArrayOf(100)))
        assertNull(AccessoryLogic.batteryPercent(byteArrayOf(101)))
        assertNull(AccessoryLogic.batteryPercent(byteArrayOf(-1)))
        assertNull(AccessoryLogic.batteryPercent(byteArrayOf()))
        assertNull(AccessoryLogic.batteryPercent(byteArrayOf(20, 30)))
        assertNull(AccessoryLogic.batteryPercent(null))
    }

    @Test
    fun newConnectionsNeedNoSetupAndOnlyLiveReadingsSurvive() {
        val live = LiveBatteries<String>()
        val a = AccessoryLevel("Audio", 82)
        val b = AccessoryLevel("Gafas", 64)
        fun show(vararg devices: String) = live.visible(live.devices(), devices.toSet(), 13)
        assertEquals(emptyList<AccessoryLevel>(), show("a"))
        live.report("a", a, 10)
        assertEquals(listOf(a), show("a", "unknown"))
        live.report("b", b, 11)
        assertEquals(listOf(a, b), show("b", "a"))
        assertEquals(listOf(b), show("b"))
        assertEquals(emptyList<AccessoryLevel>(), show())
        assertEquals(emptyList<AccessoryLevel>(), show("a", "b"))
    }

    @Test fun unsupportedExpiredAndMissingLevelsDoNotLeaveSlots() {
        val r = LiveBatteries<Int>()
        val valid = AccessoryLevel("Cascos", 0)
        r.report(1, valid, 0)
        r.report(2, valid.copy(percent = 101), 0)
        assertEquals(listOf(valid), r.visible(r.devices(), setOf(1, 2), 0))
        r.report(1, valid.copy(percent = -1), 1)
        assertEquals(emptySet<Int>(), r.devices())
        r.report(1, valid.copy(percent = 100), 0)
        assertEquals(emptyList<AccessoryLevel>(), r.visible(r.devices(), setOf(1), LiveBatteries.MAX_AGE_MS + 1))
        assertEquals(emptySet<Int>(), r.devices())
    }

    @Test fun disconnectAndBluetoothOffInvalidateInFlightReadsEvenAfterReconnect() {
        val r = LiveBatteries<Int>()
        val level = AccessoryLevel("Audio", 55)
        val old = r.begin(1)
        r.forget(1)
        val fresh = r.begin(1)
        r.finish(1, old, level, 1)
        assertEquals(emptySet<Int>(), r.devices())
        r.finish(1, fresh, level, 2)
        assertEquals(setOf(1), r.devices())
        val pending = r.begin(2)
        r.clear()
        r.finish(2, pending, level, 3)
        assertEquals(emptySet<Int>(), r.devices())
    }

    @Test fun twoSourcesCannotDuplicateADeviceOrHideANewerReport() {
        val r = LiveBatteries<Int>()
        val level = AccessoryLevel("Audio", 94)
        val ticket = r.begin(1)
        r.report(1, level, 1)
        r.finish(1, ticket, level.copy(percent = 70), 2)
        r.finish(1, r.begin(1), null, 3)
        assertEquals(listOf(level), r.visible(r.devices(), setOf(1), 4))
        r.finish(2, r.begin(2), level, 5)
        assertEquals(2, r.visible(r.devices(), setOf(1, 2), 6).size)
        r.finish(2, r.begin(2), null, 7)
        assertEquals(listOf(level), r.visible(r.devices(), setOf(1, 2), 8))
    }
}
