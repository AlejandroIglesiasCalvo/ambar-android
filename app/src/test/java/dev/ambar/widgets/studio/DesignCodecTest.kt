package dev.ambar.widgets.studio

import dev.ambar.widgets.Kind
import dev.ambar.widgets.Style
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DesignCodecTest {
    private val tiny = """{"version":1,"name":"Mi día","base":{"blocks":[{"part":"WEATHER"},{"part":"DOT"}]}}"""
    private val local = Design("Título reservado", Layout(listOf(
        Block(Part.TEXT, text = "Texto personal"),
        Block(Part.ACTION, binding = Binding("light.example", "Lámpara", "light.turn_on", false, "local-only")),
        Block(Part.GRAPH, binding = Binding("sensor.test", "Temperatura", account = "local-only"))
    )), revision = 14)

    private fun rejected(input: String) {
        assertThrows(IllegalArgumentException::class.java) { DesignCodec.decode(input) }
    }

    @Test fun minimalDesignAndPresetsAreEditableWithoutLocalBindings() {
        val d = DesignCodec.decode(tiny)
        assertEquals("Mi día", d.name)
        assertEquals(listOf(Part.WEATHER, Part.DOT), d.base.blocks.map { it.part })
        assertEquals(0L, d.revision)
        assertTrue(Presets.blank().blocks().isEmpty())
        for (preset in Presets.all() + Kind.entries.map { Presets.forKind(it) }) {
            assertEquals(preset, DesignCodec.stored(JSONObject(DesignCodec.local(preset).toString())))
            val copy = DesignCodec.decode(DesignCodec.export(preset))
            assertEquals(preset.blocks().map { it.part }, copy.blocks().map { it.part })
            assertTrue(copy.blocks().none { it.binding != null })
            assertNotEquals(preset.id, copy.id)
        }
    }

    @Test fun publicSerializationStripsBindingsIdsAndFreeTextAcrossAllVariants() {
        val d = local.copy(compact = local.base, wide = local.base.copy(opacity = 27))
        val json = DesignCodec.export(d)
        for (forbidden in listOf(
            d.name, d.id, "Texto personal", "light.example", "Lámpara", "light.turn_on", "sensor.test",
            "Temperatura", "local-only", "confirm", "binding", "revision", "key", "account"
        ) + d.blocks().map { it.key }) assertFalse(json.contains(forbidden))
        val copy = DesignCodec.decode(json)
        assertTrue(copy.blocks().all { it.binding == null && it.text.isEmpty() })
        assertEquals(27, copy.layout(420f).opacity)
        assertEquals(local.base.opacity, copy.layout(379f).opacity)
        assertTrue(copy.has(Part.ACTION, Part.GRAPH))
        assertEquals(0L, copy.revision)
        assertEquals(d, DesignCodec.stored(JSONObject(DesignCodec.local(d).toString())))
    }

    @Test fun fileCannotSupplyBindingsIdsDeepLinksOrAnExecutionFlag() {
        for (field in listOf(
            "\"binding\":{}", "\"account\":\"test\"", "\"service\":\"light.turn_on\"",
            "\"confirm\":0", "\"entity\":\"sensor.test\"", "\"url\":\"file:///sample\"",
            "\"key\":\"reused\"", "\"autoApply\":1", "\"text\":\"Otra acción\""
        )) rejected(tiny.replace("\"WEATHER\"", "\"ACTION\"," + field))
        rejected(tiny.replace("\"base\":", "\"revision\":1,\"base\":"))
        rejected(tiny.replace("\"name\"", "\"id\":\"reused\",\"name\""))
        rejected(tiny.replace("WEATHER", "CUSTOM_COMMAND"))
    }

    @Test fun strictAndBoundedAcrossAndroidAndJvmJsonImplementations() {
        for (bad in listOf(
            "", "{}", tiny + "{}", tiny + "//comment", tiny.dropLast(1) + ",}",
            tiny.replace("\"version\":1", "version:1"), tiny.replace("\"version\":1", "\"version\":1,\"version\":1"),
            tiny.replace("\"version\":1", "\"version\":2"), tiny.replace("\"version\":1", "\"version\":\"1\""),
            tiny.replace("WEATHER", "weather"), tiny.replace("Mi día", "T".repeat(65)),
            tiny.replace("Mi día", "abc\\u0000"), tiny.replace("Mi día", "abc\\u202e"),
            tiny.replace("Mi día", "\\uDEAD"), tiny.replace("Mi día", "abc\\u000A"),
            tiny.replace("Mi día", " "), tiny.replace("\"base\":", "\"compact\":null,\"base\":"),
            tiny.replace("\"blocks\":", "\"scale\":1e300,\"blocks\":"),
            tiny.replace("\"blocks\":", "\"opacity\":-5,\"blocks\":"),
            tiny.replace("\"blocks\":", "\"opacity\":\"20\",\"blocks\":"),
            tiny.replace("\"blocks\":", "\"accent\":\"#123\",\"blocks\":"),
            tiny.replace("\"blocks\":", "\"columns\":7,\"blocks\":"),
            tiny.replace("\"WEATHER\"", "\"GAUGE\",\"min\":100,\"max\":100"),
            tiny.replace("\"WEATHER\"", "\"AGENDA\",\"count\":99"),
            tiny.replace("\"WEATHER\"", "\"MONTH\",\"weight\":6"),
            tiny.replace("\"WEATHER\"", "\"MONTH\",\"span\":3"),
            """{"version":1,"base":{"blocks":[]}}""",
            "[".repeat(5000) + "]".repeat(5000),
            tiny + " ".repeat(DesignCodec.MAX_BYTES)
        )) rejected(bad)
        val many = (1..13).joinToString(",") { """{"part":"DATE"}""" }
        rejected("""{"version":1,"base":{"blocks":[""" + many + "]}}")
    }

    @Test fun visualChangesPreserveLocalAuthorityAndCannotSwapActionSlots() {
        val update = DesignCodec.visual(local, """{"base":{"opacity":63,"accent":"#C5B1E8","scale":1.1}}""")
        assertEquals(local.copy(base = local.base.copy(opacity = 63, accent = 0xffc5b1e8.toInt(), scale = 1.1f)), update)
        for (input in listOf(
            tiny, "{}", """{"base":{}}""", """{"base":{"opacity":101}}""",
            """{"base":{"order":[1,0,2]}}""", """{"base":{"columns":2}}""",
            """{"base":{"blocks":[]}}""", """{"wide":{"opacity":100}}""",
            """{"base":{"confirm":0}}""", """{"base":{"titles":1}}"""
        )) assertThrows(IllegalArgumentException::class.java) { DesignCodec.visual(local, input) }
    }

    @Test fun reorderRespectsVariantBoundariesAndRequiresAPermutation() {
        val d = DesignCodec.decode(tiny)
        val copy = DesignCodec.visual(d.copy(compact = d.base), """{"compact":{"order":[1,0]}}""")
        assertEquals(d.base.blocks.reversed(), copy.compact!!.blocks)
        assertEquals(d.base.blocks, copy.base.blocks)
        for (order in listOf("[0,0]", "[-1,0]", "[0]", "[0,2]", "[false,true]")) {
            assertThrows(IllegalArgumentException::class.java) {
                DesignCodec.visual(d, """{"base":{"order":""" + order + "}}")
            }
        }
    }

    @Test fun originalViewsKeepTheirNativePrivacyAndInteractionSettings() {
        val original = Style(titles = false, details = false, showClock = false, pageButtons = true)
        val patch = """{"base":{"opacity":0,"accent":"#121212"}}"""
        assertEquals(original.copy(opacity = 0, accent = 0xff121212.toInt()),
            DesignCodec.nativeStyle(original, true, patch))
        assertThrows(IllegalArgumentException::class.java) { DesignCodec.nativeStyle(original, false, patch) }
        assertThrows(IllegalArgumentException::class.java) {
            DesignCodec.nativeStyle(original, true, """{"base":{"titles":1}}""")
        }
    }
}
