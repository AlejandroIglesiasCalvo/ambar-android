package dev.ambar.widgets.studio

import dev.ambar.widgets.Kind
import dev.ambar.widgets.studio.Part.*

/** Editable starting points. The existing native views remain in use until a design is applied. */
internal object Presets {
    fun blank() = Design("Nuevo diseño", Layout(emptyList()))

    fun all(): List<Design> = listOf(
        day(),
        Design("Energía", Layout(listOf(
            Block(POWER), Block(ENERGY), Block(GRAPH, span = 2, weight = 2),
            Block(HOME), Block(REFRESH)
        ), accent = 0xffa9c9a8.toInt())),
        Design("Sensores y controles", Layout(listOf(
            Block(SENSOR), Block(GAUGE), Block(GRAPH, span = 2, weight = 2),
            Block(ACTION), Block(HOME)
        ), accent = 0xffc5b1e8.toInt())),
        forKind(Kind.MONTH), forKind(Kind.WEATHER), forKind(Kind.LOCK_CLOCK),
        forKind(Kind.LOCK_AGENDA)
    )

    private fun day(): Design {
        val top = listOf(Block(DATE), Block(WEATHER))
        val appointments = Block(AGENDA, span = 2, weight = 2)
        val shortcut = Block(DOT)
        val energy = Block(ENERGY)
        val base = Layout(top + listOf(appointments, shortcut.copy(span = 2)))
        return Design(
            "Mi día", base,
            wide = base.copy(blocks = top + listOf(appointments.copy(count = 3), shortcut, energy))
        )
    }

    fun forKind(kind: Kind): Design {
        val layout = when (kind) {
            Kind.TODAY -> Layout(listOf(Block(DATE), Block(WEATHER), Block(AGENDA, span = 2, weight = 2)))
            Kind.MONTH -> Layout(listOf(
                Block(MONTH, span = 2, weight = 3), Block(AGENDA, span = 2, weight = 2, count = 4)
            ), opacity = 95)
            Kind.CLOCK -> Layout(listOf(Block(CLOCK), Block(DOT), Block(DATE, span = 2)), opacity = 72)
            Kind.WEATHER -> Layout(listOf(Block(WEATHER), Block(DOT), Block(DATE, span = 2)), opacity = 72)
            Kind.HOME -> Layout(listOf(
                Block(POWER), Block(ENERGY), Block(WEATHER, span = 2), Block(HOME), Block(REFRESH)
            ), opacity = 76)
            Kind.LOCK_CLOCK -> Layout(listOf(
                Block(CLOCK), Block(WEATHER), Block(DATE, span = 2)
            ), opacity = 0)
            Kind.LOCK_AGENDA -> Layout(listOf(
                Block(AGENDA, span = 2, weight = 2, count = 3),
                Block(ACCESSORIES, span = 2)
            ), opacity = 72)
            Kind.CUSTOM -> return day()
        }
        return Design(kind.title, layout)
    }
}
