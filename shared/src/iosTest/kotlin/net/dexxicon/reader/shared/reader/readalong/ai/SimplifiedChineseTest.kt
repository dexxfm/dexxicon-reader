package net.dexxicon.reader.shared.reader.readalong.ai

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #898 — Apple's own conversion, by its ICU name. Runs on a Mac only. */
class SimplifiedChineseTest {
    @Test
    fun traditionalCharactersBecomeSimplified() {
        assertEquals("老人坐在门口，慢慢地修他的渔网。", simplifiedChinese("老人坐在門口，慢慢地修他的漁網。"))
    }

    @Test
    fun simplifiedTextStaysAsItIs() {
        assertEquals("他的母亲从厨房里走出来", simplifiedChinese("他的母亲从厨房里走出来"))
    }
}
