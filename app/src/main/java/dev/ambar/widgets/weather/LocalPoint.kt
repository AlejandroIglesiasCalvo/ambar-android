package dev.ambar.widgets.weather

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.*

/** A short-lived point for offline lookup. Only its coarser Cell can enter the HTTP client. */
internal class LocalPoint private constructor(
    private val x: Int,
    private val y: Int,
    val accuracy: Float,
    val age: Long,
    val cell: Cell
) {
    companion object {
        fun from(latitude: Double, longitude: Double, accuracy: Float, age: Long, precise: Boolean): LocalPoint? {
            if (accuracy !in 0f..20_000f) return null
            val cell = Cell.from(latitude, longitude, age, precise) ?: return null
            // Retain at most ~11 m for the polygon test. Discard sub-km detail in approximate mode.
            val scale = if (precise) 10000 else 100
            fun local(value: Double) = (value * scale).roundToInt() * (10000 / scale)
            return LocalPoint(local(longitude), local(latitude), accuracy, age, cell)
        }
    }

    fun place(open: (String) -> InputStream): String {
        if (accuracy > 5000f) return "Zona aproximada"
        if (y in 270000..440000 && x in -190000..50000) {
            municipality(open("weather-municipalities.bin"))?.let { return it }
        }
        return nearby(open("weather-places.bin"))
    }

    // Sorted southern edges and bounding boxes let us skip almost all polygon bodies.
    // Test even/odd crossings of all rings, including enclaves and holes.
    private fun municipality(input: InputStream): String? = DataInputStream(input.buffered()).use { data ->
        repeat(data.readInt()) {
            val south = data.readInt()
            if (south > y) return null
            val north = data.readInt()
            val west = data.readInt()
            val east = data.readInt()
            val size = data.readInt()
            if (y > north || x !in west..east) {
                check(data.skipBytes(size) == size)
            } else {
                val name = ByteArray(data.readUnsignedByte())
                data.readFully(name)
                var inside = false
                repeat(data.readUnsignedShort()) {
                    val count = data.readInt()
                    var a = west + data.readUnsignedShort()
                    var b = south + data.readUnsignedShort()
                    repeat(count - 1) {
                        val u = west + data.readUnsignedShort()
                        val v = south + data.readUnsignedShort()
                        if ((b > y) != (v > y) && x < a + (u - a).toDouble() * (y - b) / (v - b)) inside = !inside
                        a = u
                        b = v
                    }
                }
                if (inside) return String(name, Charsets.UTF_8)
            }
        }
        null
    }

    private fun nearby(input: InputStream): String = DataInputStream(input.buffered()).use { data ->
        val scale = cos(Math.toRadians(y / 10000.0))
        var best = 3600.0 * 3600.0 // Approximately 40 km.
        var name = "Zona actual"
        for (i in 0 until data.readInt()) {
            val dy = data.readShort().toInt() * 100 - y
            if (dy > 3600) break
            val dx = abs(data.readShort().toInt() * 100 - x)
            val length = data.readUnsignedByte()
            val distance = dy.toDouble() * dy + (min(dx, 3600000 - dx) * scale).pow(2)
            if (distance < best) {
                val bytes = ByteArray(length)
                data.readFully(bytes)
                name = String(bytes, Charsets.UTF_8)
                best = distance
            } else check(data.skipBytes(length) == length)
        }
        name
    }
}
