package net.dexxicon.reader.core.datastore

/**
 * issue #699 — what a tap on a page does, by where it is across the screen, in every reader: a
 * quarter at each side turns the page, and the half in the middle shows or hides the controls.
 */
enum class ReaderTapZone {
    LEFT, MIDDLE, RIGHT;

    /**
     * Whether a tap here turns to the next page (true) or the one before (false), or neither
     * (null). In a right-to-left book the next page is on the left (issue #894).
     */
    fun turnsForward(rightToLeft: Boolean): Boolean? = when (this) {
        LEFT -> rightToLeft
        RIGHT -> !rightToLeft
        MIDDLE -> null
    }

    companion object {
        private const val SIDE = 0.25f

        /** The zone at [fraction] of the width, from 0 at the left edge to 1 at the right. */
        fun at(fraction: Float): ReaderTapZone = when {
            fraction < SIDE -> LEFT
            fraction > 1f - SIDE -> RIGHT
            else -> MIDDLE
        }
    }
}
