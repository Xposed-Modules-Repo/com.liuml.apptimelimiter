package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Bounds
import com.liuml.apptimelimiter.core.EmbeddedSafeAreaPolicy.Edges
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedSafeAreaPolicyTest {
    @Test fun screenEdgeMountUsesUnconsumedStatusAndGestureEdges() {
        val window = Bounds(0, 0, 1080, 2400)
        assertEquals(Edges(top = 96, bottom = 63),
            EmbeddedSafeAreaPolicy.remaining(window, window, Edges(top = 96, bottom = 63)))
    }

    @Test fun mountThatAlreadyAvoidsBarsDoesNotDoublePad() {
        val window = Bounds(0, 0, 1080, 2400)
        val panel = Bounds(20, 96, 1060, 2327)
        assertEquals(Edges(),
            EmbeddedSafeAreaPolicy.remaining(window, panel, Edges(20, 96, 20, 63)))
    }

    @Test fun landscapeCutoutAndSideNavigationRespectOffsetTaskFrame() {
        val window = Bounds(400, 50, 1520, 740)
        val panel = Bounds(425, 66, 1470, 715)
        assertEquals(Edges(40, 16, 24, 10),
            EmbeddedSafeAreaPolicy.remaining(window, panel, Edges(65, 32, 74, 35)))
    }

    @Test fun transientBarChangesRecalculateFromGeometryAndDoNotAccumulate() {
        val window = Bounds(0, 0, 1080, 2400)
        val panel = Bounds(0, 24, 1080, 2380)
        val visible = Edges(top = 96, bottom = 63)
        assertEquals(Edges(top = 72, bottom = 43), EmbeddedSafeAreaPolicy.remaining(window, panel, visible))
        assertEquals(Edges(bottom = 43), EmbeddedSafeAreaPolicy.remaining(window, panel, Edges(bottom = 63)))
        assertEquals(Edges(top = 72, bottom = 43), EmbeddedSafeAreaPolicy.remaining(window, panel, visible))
    }
}
