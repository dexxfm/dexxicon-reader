package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReadingStatusTest {

    @Test
    fun `a finished book is labelled Finished, not Read`() {
        // issue #820 — BookOrbit, Grimmory and others say "Finished"; "Read" also means the verb.
        assertThat(ReadingStatus.READ.label).isEqualTo("Finished")
        assertThat(ReadingStatus.entries.map { it.label })
            .containsExactly("Unread", "Want to read", "Reading", "On hold", "Rereading", "Finished", "Did not finish")
            .inOrder()
    }

    @Test
    fun `the label is display only, servers still send read`() {
        assertThat(ReadingStatus.fromServer("READ")).isEqualTo(ReadingStatus.READ)
        assertThat(ReadingStatus.fromServer("read")).isEqualTo(ReadingStatus.READ)
        assertThat(ReadingStatus.fromServer("Finished")).isNull()
        assertThat(ReadingStatus.READ.name).isEqualTo("READ")
    }
}
