package com.kuinone.dsh.wear.ui

/**
 * Optical centring for a single-line label drawn inside a fixed-height box (a button pill, a
 * command row, a chip).
 *
 * Centring the line box is not the same as centring what the eye sees: the box is split by the
 * font's [ascent] and descent, and any face whose ascent runs long leaves the glyph ink sitting
 * high. Measuring the real ink and nudging by the difference keeps the label centred on every
 * device instead of only on the one the layout was tuned against.
 */
internal object LabelInk {

    /**
     * Vertical offset in px to add to the text so its ink is centred in the box.
     *
     * Positive means the ink currently sits above the centre, so the label must move down.
     *
     * @param linePx height of the text's layout box
     * @param ascent the font's ascent, negative as reported by [android.graphics.Paint.FontMetrics]
     * @param inkTop ink top relative to the baseline, negative
     * @param inkBottom ink bottom relative to the baseline
     */
    fun offsetPx(linePx: Float, ascent: Float, inkTop: Float, inkBottom: Float): Float {
        val inkMiddleFromTop = -ascent + (inkTop + inkBottom) / 2f
        return linePx / 2f - inkMiddleFromTop
    }
}
