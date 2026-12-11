package com.kuinone.dsh.wear.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The label-centring rule, checked against the three metric shapes that actually occur on wear:
 * a symmetric Latin face, Roboto's long descent, and the CJK fallback whose ascent eats most of
 * the em box. The last one is the case users reported as "text sits high".
 */
class LabelInkTest {

    // All figures are in px for a 12sp label at 1.0 density: the em box is 12px tall.
    private val em = 12f
    private val linePx = em * 1.02f

    @Test
    fun symmetricMetricsNeedNoNudge() {
        // A box exactly as tall as the em, split evenly by ascent and descent, with ink filling it:
        // nothing to correct.
        val ascent = -em / 2f
        val offset = LabelInk.offsetPx(em, ascent, -em / 2f, em / 2f)
        assertEquals(0f, offset, 0.001f)
    }

    @Test
    fun latinCapsSitOnTheBaselineAndPullDown() {
        // Roboto: ascent -0.928em, caps occupy 0.71em above the baseline, nothing below.
        val ascent = -0.928f * em
        val offset = LabelInk.offsetPx(linePx, ascent, -0.71f * em, 0f)
        // ink middle = 0.928 - 0.355 = 0.573em from the top; box middle is 0.51em -> pull up
        assertEquals(-0.063f * em, offset, 0.01f)
    }

    @Test
    fun cjkFallbackWithLongAscentIsPushedDown() {
        // Noto Sans CJK: ascent -0.88em, glyphs fill 0.88em and sit above the baseline.
        val ascent = -0.88f * em
        val offset = LabelInk.offsetPx(linePx, ascent, -0.88f * em, 0f)
        // ink middle = 0.88 - 0.44 = 0.44em; box middle 0.51em -> the label is too high, move down
        assertTrue("ink should move down, offset was $offset", offset > 0.05f * em)
        assertEquals(0.07f * em, offset, 0.01f)
    }

    @Test
    fun inkBelowTheBaselineIsPulledUp() {
        // Descenders-only measurement (e.g. a label with "g"): ink hangs under the baseline.
        val ascent = -0.928f * em
        val offset = LabelInk.offsetPx(linePx, ascent, 0f, 0.21f * em)
        assertTrue("ink should move up, offset was $offset", offset < -0.05f * em)
    }
}
