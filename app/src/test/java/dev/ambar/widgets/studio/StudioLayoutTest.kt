package dev.ambar.widgets.studio

import org.junit.Assert.*
import org.junit.Test

class StudioLayoutTest {
    @Test fun autoPairsAdjacentSmallBlocksAndKeepsSpanningRowsIntact() {
        val blocks = listOf(Block(Part.DATE), Block(Part.CLOCK), Block(Part.AGENDA, span = 2),
            Block(Part.DOT), Block(Part.MONTH, span = 2))
        val layout = Layout(blocks)
        val cells = StudioLayout.cells(layout, 314f, 441f)
        assertEquals(blocks, cells.map { it.block })
        assertEquals(listOf(0f, 157f, 0f, 0f, 0f), cells.map { it.x })
        assertEquals(listOf(157f, 157f, 314f, 314f, 314f), cells.map { it.width })
        assertEquals(cells[0].y, cells[1].y, 0f)
        assertTrue(cells.last().height > cells.first().height)
        assertTrue(StudioLayout.cells(layout, 198f, 441f).all { it.width == 198f })
        assertTrue(StudioLayout.cells(layout.copy(columns = 1), 471f, 441f).all { it.width == 471f })
        assertEquals(99f, StudioLayout.cells(layout.copy(columns = 2), 198f, 441f).first().width, 0f)
    }

    @Test fun fullLayoutsTileTheHostWithNoOverlapAtEveryWidth() {
        val blocks = List(12) {
            Block(Part.entries[it], span = if (it % 4 == 2) 2 else 1, weight = it % 3 + 1, count = it % 6 + 1)
        }
        for (columns in 0..2) for (width in listOf(96f, 153f, 235f, 313.75f, 470f, 821f)) {
            val layout = Layout(blocks, columns = columns)
            val perfect = StudioLayout.recommendedHeight(layout, width)
            for (height in listOf(42f, 166f, 553.5f, perfect)) {
                val cells = StudioLayout.cells(layout, width, height)
                assertEquals(12, cells.size)
                var end = 0f
                for ((y, row) in cells.groupBy { it.y }) {
                    assertEquals(end, y, .001f)
                    var edge = 0f
                    for (cell in row) {
                        assertEquals(edge, cell.x, .001f)
                        assertTrue(cell.height > 0 && cell.width > 0)
                        assertEquals(row.first().height, cell.height, 0f)
                        edge += cell.width
                    }
                    assertEquals(width, edge, .001f)
                    end += row.first().height
                }
                assertEquals(height, end, .001f)
            }
        }
    }

    @Test fun actionsKeepTheirTouchAreaAndWeightDistributesSurplus() {
        val layout = Layout(listOf(Block(Part.MONTH), Block(Part.ACTION), Block(Part.DATE)), columns = 1)
        val small = StudioLayout.cells(layout, 303f, 100f)
        assertTrue(small[1].height >= 48f)
        val rows = Layout((1..3).map { Block(Part.DATE, span = 2, weight = it) })
        val heights = StudioLayout.cells(rows, 303f, 231f).map { it.height }
        assertTrue(heights[0] < heights[1] && heights[1] < heights[2])
    }

    @Test fun previewAndLiveHostChooseTheSameVariant() {
        val base = Layout(listOf(Block(Part.CLOCK)))
        val wide = Layout(listOf(Block(Part.DOT), Block(Part.DATE)))
        val design = Design("Prueba", base, wide = wide)
        assertSame(base, design.layout(379.9f))
        assertSame(wide, design.layout(380f))
        assertTrue(StudioLayout.cells(Layout(emptyList()), 313f, 166f).isEmpty())
        assertTrue(StudioLayout.cells(base, Float.NaN, 166f).isEmpty())
    }
}
