package com.yugahashimoto.andpilot.engine

import com.yugahashimoto.andpilot.accessibility.UiNodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SetOfMarkLayoutTest {

    @Test
    fun computeTags_capsAtMaximum120TagsAndSkipsPasswordNodes() {
        val nodes = (1..150).map { i ->
            UiNodeSnapshot(
                index = i,
                text = "Item $i",
                contentDescription = null,
                viewId = "com.example:id/item_$i",
                className = "android.widget.Button",
                clickable = true,
                editable = false,
                scrollable = false,
                isPassword = (i % 25 == 0),
                boundsCenterX = 100 + (i % 10) * 90,
                boundsCenterY = 100 + (i / 10) * 120,
            )
        }

        val tags = SetOfMarkLayout.computeTags(nodes)

        assertEquals(SetOfMarkLayout.MAX_TAGS, tags.size)
        assertEquals(1, tags.first().id)
        assertEquals(120, tags.last().id)
        assertTrue(tags.none { it.nodeIndex % 25 == 0 })
    }

    @Test
    fun computeTags_avoidsOverlapForIdenticalCoordinatesAndClampsToScreen() {
        val overlappingNodes = listOf(
            UiNodeSnapshot(
                index = 1,
                text = "First",
                contentDescription = null,
                viewId = null,
                className = "android.widget.Button",
                clickable = true,
                editable = false,
                scrollable = false,
                isPassword = false,
                boundsCenterX = 500,
                boundsCenterY = 500,
            ),
            UiNodeSnapshot(
                index = 2,
                text = "Second",
                contentDescription = null,
                viewId = null,
                className = "android.widget.Button",
                clickable = true,
                editable = false,
                scrollable = false,
                isPassword = false,
                boundsCenterX = 500,
                boundsCenterY = 500,
            ),
            UiNodeSnapshot(
                index = 3,
                text = "Edge",
                contentDescription = null,
                viewId = null,
                className = "android.widget.Button",
                clickable = true,
                editable = false,
                scrollable = false,
                isPassword = false,
                boundsCenterX = 0,
                boundsCenterY = 0,
            ),
        )

        val tags = SetOfMarkLayout.computeTags(
            nodes = overlappingNodes,
            screenWidth = 1080,
            screenHeight = 2400,
        )

        assertEquals(3, tags.size)
        val first = tags[0]
        val second = tags[1]
        val separated = abs(first.tagX - second.tagX) >= SetOfMarkLayout.DEFAULT_TAG_WIDTH ||
            abs(first.tagY - second.tagY) >= SetOfMarkLayout.DEFAULT_TAG_HEIGHT
        assertTrue("Overlapping tags should be separated", separated)

        val edge = tags[2]
        assertTrue(edge.tagX >= SetOfMarkLayout.DEFAULT_TAG_WIDTH / 2)
        assertTrue(edge.tagY >= SetOfMarkLayout.DEFAULT_TAG_HEIGHT / 2)
    }
}
