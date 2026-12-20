package dev.ambar.widgets.studio

import dev.ambar.widgets.Instance
import dev.ambar.widgets.Kind
import dev.ambar.widgets.Style
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class LibraryModelTest {
    @Test fun copyGetsAnIndependentIdentityAndKeepsTheOriginalUntouched() {
        val source = Presets.all().first().copy(name = "a".repeat(54) + "📅", revision = 5)
        val copy = source.libraryCopy(duplicate = true)
        assertTrue(copy.name.startsWith("Copia de "))
        assertTrue(copy.name.length <= 64)
        assertNotEquals(source.id, copy.id)
        assertEquals(0L, copy.revision)
        assertEquals(5L, source.revision)
        assertEquals(source.base, copy.base)
        assertEquals(source.compact, copy.compact)
        assertEquals(source.wide, copy.wide)
        assertNotNull(DesignCodec.local(copy))
    }

    @Test fun editingAnExistingWidgetStartsFromItsAppearanceOrItsCurrentDesign() {
        val savedStyle = Style(opacity = 0, accent = 0xffacf016.toInt(), scale = .94f)
        val slot = Placement(Instance(42, Kind.LOCK_CLOCK, savedStyle), null, 0, false, "300 × 90 dp")
        val layout = slot.startingPoint().base
        assertEquals(savedStyle.accent, layout.accent)
        assertEquals(savedStyle.opacity, layout.opacity)
        assertEquals(savedStyle.scale, layout.scale, .001f)
        assertTrue(layout.blocks.any { it.part == Part.CLOCK })
        val custom = Presets.all().first()
        assertSame(custom, slot.copy(design = custom).startingPoint())
    }

    @Test fun importIsBoundedEvenIfTheProviderDoesNotReportItsLength() {
        val stream = ByteArrayInputStream(ByteArray(DesignCodec.MAX_BYTES + 50))
        assertTrue(runCatching { readTemplate(stream) }.isFailure)
        assertEquals(49, stream.available())
        assertTrue(runCatching { readTemplate(ByteArrayInputStream(byteArrayOf())) }.isFailure)
        val payload = DesignCodec.export(Presets.all().first()).toByteArray()
        val invalidUtf8 = payload + 0xff.toByte()
        assertTrue(runCatching { readTemplate(invalidUtf8.inputStream()) }.isFailure)
        val template = readTemplate(payload.inputStream())
        assertTrue(template.base.blocks.isNotEmpty())
        assertTrue(template.blocks().none { it.binding != null })
    }
}
