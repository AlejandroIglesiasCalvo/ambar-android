package dev.ambar.widgets.studio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ControlPolicyTest {
    private val light = Binding("light.example", "Luz de prueba", "light.turn_on", true, "local-test")
    private val action = Block(Part.ACTION, key = "switch", binding = light)
    private val model = Design("Casa", Layout(listOf(action)), id = "test", revision = 2L)
    private val token = requireNotNull(ControlPolicy.token(12, model, action))

    @Test fun resolvesOnlyTheOriginalSlotOnItsOwnInstallation() {
        assertEquals(light, ControlPolicy.resolve(12, model, token, light.account))
        assertFalse(token.contains(light.entity))
        assertFalse(token.contains(light.account))
        assertFalse(token.contains(light.label))
        assertNull(ControlPolicy.resolve(12, null, token, light.account))
        assertNull(ControlPolicy.resolve(12, model, token, "other"))
        assertNull(ControlPolicy.resolve(13, model, token, light.account))
        assertNull(ControlPolicy.resolve(12, model.copy(revision = 3), token, light.account))
        assertNull(ControlPolicy.resolve(12, model.copy(id = "changed"), token, light.account))
        for (replacement in listOf(
            action.copy(binding = null), action.copy(key = "different"),
            action.copy(binding = light.copy(entity = "light.other")),
            action.copy(binding = light.copy(label = "Otro nombre")),
            action.copy(binding = light.copy(service = "light.turn_off")),
            action.copy(binding = light.copy(confirm = false))
        )) {
            assertNull(ControlPolicy.resolve(12, model.copy(base = Layout(listOf(replacement))), token, light.account))
        }
    }

    @Test fun variantWithSameKeyCannotRedirectButton() {
        val alternate = action.copy(binding = light.copy(entity = "light.sample_two"))
        val design = model.copy(compact = Layout(listOf(alternate)), wide = model.base)
        val alternateToken = requireNotNull(ControlPolicy.token(12, design, alternate))
        assertNotEquals(token, alternateToken)
        assertEquals(light, ControlPolicy.resolve(12, design, token, light.account))
        assertEquals(alternate.binding, ControlPolicy.resolve(12, design, alternateToken, light.account))
    }

    @Test fun rejectsBroadTargetsAndUnsupportedControls() {
        for (bad in listOf(
            light.copy(entity = "light.all"), light.copy(entity = "light.none"),
            light.copy(entity = "light.example,light.other"), light.copy(entity = "LIGHT.A"),
            light.copy(entity = "sensor.test"), light.copy(entity = "light.example/../"),
            light.copy(service = "light.toggle"), light.copy(service = "switch.turn_on"),
            light.copy(account = ""), light.copy(parameter = "arbitrary"),
            light.copy(label = "\u202Eexample"), light.copy(label = "")
        )) assertNull(ControlPolicy.token(12, model, action.copy(binding = bad)))
        assertNull(ControlPolicy.token(-1, model, action))
        assertNull(ControlPolicy.token(12, model, action.copy(part = Part.GRAPH)))
        assertNull(ControlPolicy.token(12, model, action.copy(binding = null)))
    }

    @Test fun validatesSensorTypesAndTemperatures() {
        val sensor = light.copy(entity = "sensor.example", service = "")
        assertTrue(ControlPolicy.valid(Part.GRAPH, sensor))
        assertTrue(ControlPolicy.valid(Part.GAUGE, sensor))
        assertTrue(ControlPolicy.supports(Part.SENSOR, "binary_sensor.example"))
        assertFalse(ControlPolicy.supports(Part.GRAPH, "binary_sensor.example"))
        assertFalse(ControlPolicy.valid(Part.SENSOR, sensor.copy(service = "switch.turn_off")))
        val climate = light.copy(entity = "climate.example", service = "climate.set_temperature")
        for (value in listOf("5", "22.5", "35.0"))
            assertTrue(ControlPolicy.valid(Part.ACTION, climate.copy(parameter = value)))
        for (value in listOf("", "4.9", "35.1", "25.44", "-10", "NaN", "1e1"))
            assertFalse(ControlPolicy.valid(Part.ACTION, climate.copy(parameter = value)))
        assertEquals("Ajustar a 22,5 °C", ControlPolicy.title(climate.copy(parameter = "22.5")))
    }

    @Test fun closingTheDialogLockingOrEditingCannotDispatch() {
        var requests = 0
        fun tap(press: ControlPress, binding: Binding?, unlocked: Boolean, confirmed: Boolean) {
            if (press.take(binding, unlocked, confirmed)) requests++
        }
        val cancelled = ControlPress(light).apply { cancel() }
        tap(cancelled, light, true, true)
        val locked = ControlPress(light)
        tap(locked, light, false, true)
        tap(locked, light, true, true)
        tap(ControlPress(light), light, true, false)
        tap(ControlPress(light), null, true, true)
        tap(ControlPress(light), light.copy(confirm = false), true, true)
        assertEquals(0, requests)
        val approved = ControlPress(light)
        tap(approved, light, true, true)
        tap(approved, light, true, true)
        assertEquals(1, requests)
        val quick = light.copy(confirm = false)
        tap(ControlPress(quick), quick, true, false)
        assertEquals(2, requests)
    }

    @Test fun simultaneousPressesConsumeOnlyOneApproval() {
        val press = ControlPress(light)
        val sent = AtomicInteger()
        val start = CountDownLatch(1)
        val workers = List(8) {
            thread {
                start.await()
                if (press.take(light, true, true)) sent.incrementAndGet()
            }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(1, sent.get())
    }

    @Test fun rapidDoubleTapCannotRunTwiceEvenAfterRearming() {
        val gate = ControlGate()
        assertTrue(gate.begin(token, 100L))
        assertFalse(gate.begin(token, 101L))
        gate.end("not-the-owner", 200L)
        assertFalse(gate.begin(token, 1_300L))
        gate.end(token, 1_400L)
        assertFalse(gate.begin(token, 1_500L))
        assertTrue(gate.begin(token, 2_500L))
    }
}
