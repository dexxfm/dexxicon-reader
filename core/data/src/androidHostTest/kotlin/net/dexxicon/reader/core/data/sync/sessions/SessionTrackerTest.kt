package net.dexxicon.reader.core.data.sync.sessions

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

class SessionTrackerTest {
    private val book = SessionBook("s1", "42", ContentFormat.EPUB, "https://h/api/v1/books/files/7/download")
    private val other = SessionBook("s1", "43", ContentFormat.PDF)
    private var ids = 0
    private fun reading() = SessionTracker(SessionKind.READ, { "id${++ids}" })
    private fun listening() = SessionTracker(SessionKind.LISTEN, { "id${++ids}" })

    private val sec = 1_000L
    private val min = 60_000L

    @Test
    fun `a sitting from open to close is one session with its start and end`() {
        val t = reading()
        assertThat(t.start(book, SessionPoint(0.10, "ch1"), 0L)).isEmpty()
        t.activity(SessionPoint(0.12, "ch2"), 1 * min)
        t.activity(SessionPoint(0.15, "ch3"), 2 * min)
        val ended = t.close(3 * min)

        assertThat(ended).hasSize(1)
        val s = ended.single()
        assertThat(s.id).isEqualTo("id1")
        assertThat(s.kind).isEqualTo(SessionKind.READ)
        assertThat(s.closed).isTrue()
        assertThat(s.startedAt).isEqualTo(0L)
        assertThat(s.endedAt).isEqualTo(3 * min)
        assertThat(s.durationSeconds).isEqualTo(180)
        assertThat(s.start).isEqualTo(SessionPoint(0.10, "ch1"))
        assertThat(s.end).isEqualTo(SessionPoint(0.15, "ch3"))
        assertThat(s.book.fileUrl).isEqualTo(book.fileUrl)
        assertThat(t.hasOpenSession).isFalse()
    }

    @Test
    fun `a session under 30 seconds is dropped`() {
        val t = reading()
        t.start(book, null, 0L)
        assertThat(t.close(29 * sec)).isEmpty()

        t.start(book, null, 100 * sec)
        assertThat(t.close(130 * sec).single().durationSeconds).isEqualTo(30)
    }

    @Test
    fun `five idle minutes end the session at the last page turn, and the next turn starts another`() {
        val t = reading()
        t.start(book, SessionPoint(0.1, "a"), 0L)
        t.activity(SessionPoint(0.2, "b"), 2 * min)
        assertThat(t.tick(6 * min)).isEmpty()

        val idled = t.tick(7 * min)
        assertThat(idled).hasSize(1)
        assertThat(idled.single().endedAt).isEqualTo(2 * min)
        assertThat(idled.single().durationSeconds).isEqualTo(120)
        assertThat(t.hasOpenSession).isFalse()

        t.activity(SessionPoint(0.3, "c"), 10 * min)
        val next = t.close(12 * min).single()
        assertThat(next.id).isEqualTo("id2")
        assertThat(next.startedAt).isEqualTo(10 * min)
        assertThat(next.start).isEqualTo(SessionPoint(0.2, "b"))
        assertThat(next.end).isEqualTo(SessionPoint(0.3, "c"))
        assertThat(next.durationSeconds).isEqualTo(120)
    }

    @Test
    fun `a page turn after the idle limit closes the old session before going on`() {
        val t = reading()
        t.start(book, null, 0L)
        t.activity(null, 1 * min)
        val ended = t.activity(SessionPoint(0.5, "x"), 20 * min)
        assertThat(ended.single().endedAt).isEqualTo(1 * min)
        assertThat(t.hasOpenSession).isTrue()
    }

    @Test
    fun `a short trip to the background carries on with the same session, without the time away`() {
        val t = reading()
        t.start(book, null, 0L)
        t.activity(null, 1 * min)
        assertThat(t.pause(2 * min)).isEmpty()
        assertThat(t.isCounting).isFalse()
        assertThat(t.resume(4 * min)).isEmpty()
        assertThat(t.isCounting).isTrue()
        t.activity(null, 5 * min)

        val s = t.close(6 * min).single()
        assertThat(s.id).isEqualTo("id1")
        assertThat(s.durationSeconds).isEqualTo(4 * 60)
        assertThat(s.endedAt).isEqualTo(6 * min)
    }

    @Test
    fun `five minutes in the background end the session where it went`() {
        val t = reading()
        t.start(book, null, 0L)
        t.activity(null, 1 * min)
        t.pause(2 * min)

        val ended = t.tick(7 * min)
        assertThat(ended.single().endedAt).isEqualTo(2 * min)
        assertThat(ended.single().durationSeconds).isEqualTo(120)

        // Back in front: a new session for the same book.
        t.resume(9 * min)
        val next = t.close(10 * min).single()
        assertThat(next.id).isEqualTo("id2")
        assertThat(next.durationSeconds).isEqualTo(60)
    }

    @Test
    fun `opening another book ends the first book's session`() {
        val t = reading()
        t.start(book, null, 0L)
        val ended = t.start(other, null, 2 * min)
        assertThat(ended.single().book.bookId).isEqualTo("42")
        assertThat(t.book?.bookId).isEqualTo("43")
        assertThat(t.close(3 * min).single().book.bookId).isEqualTo("43")
    }

    @Test
    fun `progress delta comes from the first and last points`() {
        val t = reading()
        t.start(book, SessionPoint(0.25, "p1"), 0L)
        t.activity(SessionPoint(0.30, "p2"), 1 * min)
        t.activity(SessionPoint(0.40, "p3"), 2 * min)
        val row = t.close(2 * min).single().toEntity("tok", 0L)
        assertThat(row.startPercent).isEqualTo(25.0)
        assertThat(row.endPercent).isEqualTo(40.0)
        assertThat(bookOrbitReport(row, SessionSource.ANDROID).progressDelta).isEqualTo(15.0)
    }

    @Test
    fun `a checkpoint is the open session so far, under the same id`() {
        val t = reading()
        t.start(book, SessionPoint(0.1, "a"), 0L)
        assertThat(t.checkpoint(20 * sec)).isNull()
        t.activity(SessionPoint(0.2, "b"), 2 * min)

        val cp = t.checkpoint(3 * min)!!
        assertThat(cp.closed).isFalse()
        assertThat(cp.id).isEqualTo("id1")
        // Reading counts up to the last page turn.
        assertThat(cp.endedAt).isEqualTo(2 * min)
        assertThat(cp.durationSeconds).isEqualTo(120)

        val done = t.close(4 * min).single()
        assertThat(done.id).isEqualTo("id1")
        assertThat(done.durationSeconds).isAtLeast(cp.durationSeconds)
    }

    @Test
    fun `listening counts wall-clock time while it plays, without idling`() {
        val t = listening()
        val audio = book.copy(format = ContentFormat.AUDIOBOOK, fileUrl = null)
        t.start(audio, SessionPoint(0.0, "0:00:00"), 0L)
        // No activity for 20 minutes: still playing, still counting.
        assertThat(t.tick(20 * min)).isEmpty()
        assertThat(t.checkpoint(20 * min)!!.durationSeconds).isEqualTo(20 * 60)

        t.activity(SessionPoint(0.1, "0:20:00"), 20 * min)
        t.pause(20 * min)
        val ended = t.tick(26 * min)
        val s = ended.single()
        assertThat(s.kind).isEqualTo(SessionKind.LISTEN)
        assertThat(s.durationSeconds).isEqualTo(20 * 60)
        assertThat(s.endedAt).isEqualTo(20 * min)
        assertThat(s.end).isEqualTo(SessionPoint(0.1, "0:20:00"))
    }

    @Test
    fun `a short listening pause carries on with the same session`() {
        val t = listening()
        val audio = book.copy(format = ContentFormat.AUDIOBOOK)
        t.start(audio, null, 0L)
        t.pause(5 * min)
        t.start(audio, null, 8 * min)
        val s = t.close(10 * min).single()
        assertThat(s.id).isEqualTo("id1")
        assertThat(s.durationSeconds).isEqualTo(7 * 60)
    }

    @Test
    fun `reset forgets the open session`() {
        val t = reading()
        t.start(book, null, 0L)
        t.reset()
        assertThat(t.close(10 * min)).isEmpty()
        assertThat(t.book).isNull()
    }

    @Test
    fun `page fraction runs to the end on the last page`() {
        assertThat(pageFraction(1, 4)).isEqualTo(0.25)
        assertThat(pageFraction(4, 4)).isEqualTo(1.0)
        assertThat(pageFraction(9, 4)).isEqualTo(1.0)
        assertThat(pageFraction(1, 0)).isNull()
    }
}
