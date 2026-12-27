package dev.hizari.adrelay

import kotlin.math.max
import kotlin.math.min

/** Where a card goes, in dp. */
internal data class Spot(val x: Float, val y: Float, val width: Float, val height: Float)

internal class Arrangement(val spots: List<Spot>, val height: Float)

private class Row(val cards: Int, val weight: Float, val least: Float)

/**
 * Places [count] cards in [width] x [height] dp. Rows share the height by weight, but none gets lower than its least height, so the whole can be
 * higher than the page and then scrolls. [scale] is how much larger than usual the player reads, and [notes] whether a card has small print.
 */
internal fun arrange(count: Int, width: Float, height: Float, kind: LayoutKind, spacing: Float, scale: Float, notes: Boolean = false): Arrangement {
    val rows = rows(count, width > height * 1.3f, kind, notes)
    val room = height - spacing * (rows.size - 1)
    val weights = rows.fold(0f) { sum, row -> sum + row.weight }
    val spots = mutableListOf<Spot>()
    var y = 0f
    for (row in rows) {
        val cardWidth = (width - spacing * (row.cards - 1)) / row.cards
        // Not much higher than wide, or a picture would be cut to a strip.
        val rowHeight = max(row.least * scale, min(cardWidth + 124, room * row.weight / weights))
        repeat(row.cards) { spots += Spot(it * (cardWidth + spacing), y, cardWidth, rowHeight) }
        y += rowHeight + spacing
    }
    val used = y - spacing
    val down = max(0f, (height - used) / 2)
    return Arrangement(spots.map { it.copy(y = it.y + down) }, used)
}

private fun rows(count: Int, sideways: Boolean, kind: LayoutKind, notes: Boolean): List<Row> = when {
    kind == LayoutKind.List -> List(count) { Row(1, 1f, if (notes) 114f else 96f) }
    sideways && kind == LayoutKind.Grid && count > 3 -> listOf(Row((count + 1) / 2, 1f, 180f), Row(count / 2, 1f, 180f))
    sideways -> listOf(Row(count, 1f, 180f))
    kind == LayoutKind.Grid -> List((count + 1) / 2) { if (it * 2 + 1 == count) Row(1, 1f, 140f) else Row(2, 1f, 220f) }
    else -> when (count) {
        1 -> listOf(Row(1, 1f, 240f))
        2 -> List(2) { Row(1, 1f, 140f) }
        3 -> listOf(Row(1, 432f, 240f), Row(2, 312f, 232f))
        4 -> List(2) { Row(2, 1f, 232f) }
        else -> listOf(Row(1, 196f, 140f), Row(2, 268f, 232f), Row(2, 268f, 232f))
    }
}
