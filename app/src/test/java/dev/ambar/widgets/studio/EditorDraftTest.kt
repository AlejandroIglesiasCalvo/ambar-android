package dev.ambar.widgets.studio

import org.junit.Assert.*
import org.junit.Test

class EditorDraftTest {
    private val source = Design("Principal", Layout(listOf(Block(Part.CLOCK), Block(Part.DATE))), revision = 8L)

    @Test fun changingOneSizeKeepsTheOtherLinkedToAutoUntilEdited() {
        val draft = EditorDraft(source, DraftSize.BASE)
        draft.select(DraftSize.COMPACT)
        assertFalse(draft.custom)
        assertFalse(draft.changed)
        draft.update(draft.current.copy(opacity = 0))
        assertTrue(draft.custom)
        draft.select(DraftSize.BASE)
        assertEquals(DraftSize.WIDE, draft.previewFormat)
        draft.update(draft.current.copy(opacity = 99))
        assertEquals(0, draft.design.layout(379f).opacity)
        assertEquals(99, draft.design.layout(380f).opacity)
        draft.select(DraftSize.WIDE)
        draft.add(Part.MONTH)
        assertEquals(3, draft.design.layout(380f).blocks.size)
        draft.select(DraftSize.COMPACT)
        draft.reset()
        assertNull(draft.design.compact)
        assertEquals(DraftSize.COMPACT, draft.previewFormat)
        draft.select(DraftSize.BASE)
        assertEquals(DraftSize.COMPACT, draft.previewFormat)
        assertEquals(99, draft.current.opacity)
        assertEquals(2, draft.current.blocks.size)
        assertEquals(3, draft.design.layout(380f).blocks.size)
        assertEquals(75, source.base.opacity)
        assertEquals(source.id, draft.design.id)
        assertEquals(source.revision, draft.design.revision)
    }

    @Test fun addingAndRemovingRequireANonemptyLayoutAndRespectCapacity() {
        val draft = EditorDraft(Presets.blank(), DraftSize.BASE)
        assertNotNull(draft.error)
        repeat(13) { draft.add(Part.WEATHER) }
        assertEquals(12, draft.current.blocks.size)
        assertNull(draft.error)
        assertEquals(12, draft.current.blocks.map { it.key }.distinct().size)
        repeat(12) {
            draft.edit(draft.current.blocks.first().key)
            draft.remove()
        }
        assertNotNull(draft.error)
        assertNull(draft.block)
    }

    @Test fun movingBlockByKeyClampsAtEitherEndAndPreservesBody() {
        val draft = EditorDraft(source, DraftSize.COMPACT)
        val first = source.base.blocks.first()
        assertEquals(0, draft.move(first.key, -1))
        assertFalse(draft.custom)
        assertEquals(1, draft.move(first.key, 8))
        assertEquals(first, draft.current.blocks.last())
        assertEquals(-1, draft.move(first.key, -1))
        assertEquals(source.base, draft.current)
        assertEquals(0, draft.move("absent", 1))
    }

    @Test fun invalidScaleDoesNotReachTheDrawingOrTheSavedDesign() {
        val draft = EditorDraft(source, DraftSize.WIDE)
        draft.add(Part.GAUGE)
        draft.range("-6,5", "35")
        assertNull(draft.error)
        assertEquals(-6.5f, draft.block!!.min, .001f)
        assertEquals(35f, draft.block!!.max, .001f)
        draft.range("40", "35")
        assertTrue(draft.invalidLimits)
        assertNotNull(draft.error)
        assertEquals(-6.5f, draft.block!!.min, .001f)
        draft.range("1", "x")
        assertTrue(draft.invalidLimits)
        assertNull(gaugeLimits("0", "Infinity"))
        assertNull(gaugeLimits("NaN", "1"))
        assertNull(gaugeLimits("0", "1e10"))
        draft.edit(null)
        assertNull(draft.error)
    }

    @Test fun replacingABindingAlsoFollowsTheNewKeyOnlyInTheEditedSize() {
        val draft = EditorDraft(source, DraftSize.BASE)
        draft.add(Part.GRAPH)
        val unbound = draft.block!!
        draft.select(DraftSize.COMPACT)
        draft.edit(unbound.key)
        val bound = unbound.copy(key = "different", binding = Binding("sensor.example", "Temperatura"))
        draft.replace(bound)
        assertEquals(bound, draft.block)
        assertEquals(unbound, draft.design.base.blocks.last())
        assertNull(draft.design.wide)
        draft.remove()
        assertEquals(2, draft.current.blocks.size)
        assertEquals(3, draft.design.base.blocks.size)
    }

    @Test fun draftTextIsTrimmedWithoutSplittingEmojiOrAcceptingDirectionOverrides() {
        assertEquals("Café", cleanInput("Café⭐", 4))
        assertEquals("abc", cleanInput("abc😀", 4))
        assertEquals("abc", cleanInput("a\u202eb\nc\u2066", 64))
        assertEquals("x".repeat(160), cleanInput("x".repeat(165), 160))
    }
}
