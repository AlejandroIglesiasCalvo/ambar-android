package dev.ambar.widgets.studio

import kotlin.math.max

/** Dimensions in dp, shared by the preview, canvas and native hit areas. */
internal object StudioLayout {
    data class Cell(val block: Block, val x: Float, val y: Float, val width: Float, val height: Float)
    private data class Row(val blocks: List<Block>, val ideal: Float, val minimum: Float)

    private fun rows(layout: Layout, width: Float): List<Row> {
        val columns = when {
            width < 160f || layout.columns == 1 -> 1
            width >= 236f || layout.columns == 2 -> 2
            else -> 1
        }
        val blocks = layout.blocks.take(12)
        val rows = mutableListOf<Row>()
        var i = 0
        while (i < blocks.size) {
            val first = blocks[i++]
            val pair = columns == 2 && first.span == 1 && blocks.getOrNull(i)?.span == 1
            val elements = if (pair) listOf(first, blocks[i++]) else listOf(first)
            val ideal = elements.maxOf { b ->
                val height = when (b.part) {
                    Part.MONTH -> 184f
                    Part.GRAPH -> 94f
                    Part.GAUGE -> 70f
                    Part.AGENDA, Part.ACCESSORIES -> max(54f, 24f * b.count.coerceIn(1, 6) + 8f)
                    else -> 54f
                }
                height * (1f + .35f * (b.weight.coerceIn(1, 3) - 1))
            }
            // Never make a control smaller to give a tall chart more room.
            val minimum = if (elements.any { it.part == Part.ACTION }) 48f else 24f
            rows += Row(elements, ideal, minimum)
        }
        return rows
    }

    fun recommendedHeight(layout: Layout, width: Float): Float =
        rows(layout, width).sumOf { it.ideal.toDouble() }.toFloat().coerceAtLeast(54f)

    fun cells(layout: Layout, width: Float, height: Float): List<Cell> {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return emptyList()
        val rows = rows(layout, width)
        if (rows.isEmpty()) return emptyList()
        // If possible reserve 48 dp for every row, then distribute the remaining space.
        val floor = if (height >= rows.size * 48f) 48f else 0f
        val minimums = rows.map { max(floor, it.minimum) }
        val minimum = minimums.sum()
        val extra = rows.indices.map { rows[it].ideal - minimums[it] }
        val extraTotal = extra.sum()
        val out = ArrayList<Cell>()
        var y = 0f
        for ((i, row) in rows.withIndex()) {
            val h = when {
                i == rows.lastIndex -> height - y
                minimum > height -> minimums[i] * height / minimum
                else -> minimums[i] + (height - minimum) * extra[i] / extraTotal
            }
            val w = width / row.blocks.size
            for ((column, block) in row.blocks.withIndex()) {
                out += Cell(block, w * column, y, w, h)
            }
            y += h
        }
        return out
    }
}
