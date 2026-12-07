package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.UiNodeSnapshot
import kotlin.math.abs

data class MarkTag(
    val id: Int,
    val nodeIndex: Int,
    val targetX: Int,
    val targetY: Int,
    val tagX: Int,
    val tagY: Int,
    val label: String,
)

/**
 * Pure-Kotlin Set-of-Mark layout calculator for the direct distribution flavor.
 * Places non-overlapping numbered tags (up to MAX_TAGS = 120) near interactive UI elements.
 */
object SetOfMarkLayout {
    const val MAX_TAGS: Int = 120
    const val DEFAULT_TAG_WIDTH: Int = 44
    const val DEFAULT_TAG_HEIGHT: Int = 28

    fun computeTags(
        nodes: List<UiNodeSnapshot>,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400,
        tagWidth: Int = DEFAULT_TAG_WIDTH,
        tagHeight: Int = DEFAULT_TAG_HEIGHT,
    ): List<MarkTag> {
        val interactiveNodes = nodes.filter { node ->
            (node.clickable || node.editable || node.scrollable) && !node.isPassword
        }.take(MAX_TAGS)

        val placed = mutableListOf<MarkTag>()
        val safeMaxX = (screenWidth - tagWidth / 2).coerceAtLeast(tagWidth / 2)
        val safeMaxY = (screenHeight - tagHeight / 2).coerceAtLeast(tagHeight / 2)
        val safeMinX = tagWidth / 2
        val safeMinY = tagHeight / 2

        val candidateOffsets = listOf(
            0 to 0,
            0 to -tagHeight,
            tagWidth to 0,
            -tagWidth to 0,
            0 to tagHeight,
            tagWidth to -tagHeight,
            -tagWidth to -tagHeight,
            tagWidth to tagHeight,
            -tagWidth to tagHeight,
            0 to -(tagHeight * 2),
            tagWidth * 2 to 0,
            -(tagWidth * 2) to 0,
            0 to (tagHeight * 2),
        )

        interactiveNodes.forEachIndexed { idx, node ->
            val tagId = idx + 1
            var chosenX = node.boundsCenterX.coerceIn(safeMinX, safeMaxX)
            var chosenY = node.boundsCenterY.coerceIn(safeMinY, safeMaxY)

            for ((dx, dy) in candidateOffsets) {
                val candX = (node.boundsCenterX + dx).coerceIn(safeMinX, safeMaxX)
                val candY = (node.boundsCenterY + dy).coerceIn(safeMinY, safeMaxY)
                if (!overlapsAny(candX, candY, tagWidth, tagHeight, placed)) {
                    chosenX = candX
                    chosenY = candY
                    break
                }
            }

            val label = when {
                !node.text.isNullOrBlank() -> node.text.trim()
                !node.contentDescription.isNullOrBlank() -> node.contentDescription.trim()
                !node.viewId.isNullOrBlank() -> node.viewId.substringAfterLast('/')
                else -> node.className?.substringAfterLast('.') ?: "Element"
            }

            placed += MarkTag(
                id = tagId,
                nodeIndex = node.index,
                targetX = node.boundsCenterX,
                targetY = node.boundsCenterY,
                tagX = chosenX,
                tagY = chosenY,
                label = label,
            )
        }

        return placed
    }

    private fun overlapsAny(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        existing: List<MarkTag>,
    ): Boolean {
        return existing.any { other ->
            abs(other.tagX - x) < width && abs(other.tagY - y) < height
        }
    }
}
