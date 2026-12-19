package net.dexxicon.reader.core.data.sync.sessions

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingSessionsTest {
    private val orbit = Server(id = "orbit", displayName = "Orbit", baseUrl = "http://127.0.0.1:3001", type = ServerType.BOOKORBIT)
    private val grim = Server(id = "grim", displayName = "Grim", baseUrl = "http://127.0.0.1:6060", type = ServerType.GRIMMORY)
    private val komga = Server(id = "komga", displayName = "Komga", baseUrl = "http://127.0.0.1:25600", type = ServerType.KOMGA)
    private val servers = listOf(orbit, grim, komga).associateBy { it.id }

    private val dao = FakeReadingSessionDao()
    private val posted = mutableListOf<ReadingSessionEntity>()
    private var answer = SendOutcome.SENT
    private val enabled = MutableStateFlow(true)
    private var ids = 0

    private val min = 60_000L

    private fun TestScope.sessions(): ReadingSessions {
        val outbox = ReadingSessionOutbox(
            dao = dao,
            servers = { servers[it] },
            poster = { _, row -> posted += row; answer },
            sendingEnabled = { enabled.value },
            clock = { testScheduler.currentTime },
            processToken = "run",
            log = {},
        )
        return ReadingSessions(
            outbox = outbox,
            serverType = { servers[it]?.type },
            enabled = enabled,
            scope = backgroundScope,
            clock = { testScheduler.currentTime },
            newId = { "id${++ids}" },
            peeking = { serverId, bookId -> "$serverId::$bookId" in peeks },
        ).also { runCurrent() }
    }

    /** issue #822 — books on Peek. */
    private val peeks = mutableSetOf<String>()

    private fun book(server: Server, format: ContentFormat = ContentFormat.EPUB) = SessionBook(server.id, "42", format)

    @Test
    fun `a reading sitting goes to Grimmory once it ends`() = runTest {
        val s = sessions()
        s.bookOpened(book(grim), SessionPoint(0.1, "ch1"))
        advanceTimeBy(1 * min)
        s.pageTurned(grim.id, "42", SessionPoint(0.2, "ch2"))
        advanceTimeBy(1 * min)
        s.pageTurned(grim.id, "42", SessionPoint(0.3, "ch3"))
        runCurrent()
        assertThat(posted).isEmpty()

        s.bookClosed(grim.id, "42")
        runCurrent()
        val sent = posted.single()
        assertThat(sent.closed).isTrue()
        assertThat(sent.kind).isEqualTo("READ")
        assertThat(sent.durationSeconds).isEqualTo(120)
        assertThat(sent.startPercent).isEqualTo(10.0)
        assertThat(sent.endPercent).isEqualTo(30.0)
        assertThat(sent.endLocation).isEqualTo("ch3")
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `going to the background sends BookOrbit the session so far`() = runTest {
        val s = sessions()
        s.bookOpened(book(orbit), SessionPoint(0.1, "a"))
        advanceTimeBy(40_000)
        s.pageTurned(orbit.id, "42", SessionPoint(0.2, "b"))
        advanceTimeBy(5_000)
        s.background()
        runCurrent()

        val cp = posted.single()
        assertThat(cp.closed).isFalse()
        assertThat(cp.id).isEqualTo("id1")
        assertThat(cp.durationSeconds).isEqualTo(45)

        // Back within five minutes: the same session goes on.
        advanceTimeBy(2 * min)
        s.foreground()
        advanceTimeBy(1 * min)
        s.pageTurned(orbit.id, "42", SessionPoint(0.3, "c"))
        s.bookClosed(orbit.id, "42")
        runCurrent()
        assertThat(posted.last().id).isEqualTo("id1")
        assertThat(posted.last().closed).isTrue()
        assertThat(posted.last().durationSeconds).isEqualTo(105)
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `a book read on Peek records no session`() = runTest {
        peeks += "grim::42"
        val s = sessions()
        s.bookOpened(book(grim), SessionPoint(0.1, "ch1"))
        advanceTimeBy(5 * min)
        s.pageTurned(grim.id, "42", SessionPoint(0.4, "ch4"))
        advanceTimeBy(5 * min)
        s.bookClosed(grim.id, "42")
        runCurrent()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `put back on Track in the reader, the session starts from there`() = runTest {
        peeks += "grim::42"
        val s = sessions()
        s.bookOpened(book(grim), SessionPoint(0.1, "ch1"))
        advanceTimeBy(5 * min)
        peeks.clear()
        s.pageTurned(grim.id, "42", SessionPoint(0.4, "ch4"))
        advanceTimeBy(2 * min)
        s.pageTurned(grim.id, "42", SessionPoint(0.5, "ch5"))
        s.bookClosed(grim.id, "42")
        runCurrent()
        val sent = posted.single()
        assertThat(sent.startPercent).isEqualTo(40.0)
        assertThat(sent.endPercent).isEqualTo(50.0)
        assertThat(sent.durationSeconds).isEqualTo(120)
    }

    @Test
    fun `an audiobook on Peek records no listening`() = runTest {
        peeks += "orbit::42"
        val s = sessions()
        val audio = book(orbit, ContentFormat.AUDIOBOOK)
        s.playback(audio, true, SessionPoint(0.0, listeningLocation(0)))
        advanceTimeBy(3 * min)
        s.playback(audio, false, SessionPoint(0.05, listeningLocation(3 * min)))
        s.playbackStopped()
        runCurrent()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `a short look at a book records nothing`() = runTest {
        val s = sessions()
        s.bookOpened(book(grim))
        advanceTimeBy(20_000)
        s.bookClosed()
        runCurrent()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `servers that don't take sessions record nothing`() = runTest {
        val s = sessions()
        s.bookOpened(book(komga))
        advanceTimeBy(10 * min)
        s.bookClosed()
        runCurrent()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `listening counts while it plays and ends five minutes after a pause`() = runTest {
        val s = sessions()
        val audio = book(grim, ContentFormat.AUDIOBOOK)
        s.playback(audio, true, SessionPoint(0.0, listeningLocation(0)))
        advanceTimeBy(3 * min)
        s.playback(audio, false, SessionPoint(0.05, listeningLocation(3 * min)))
        runCurrent()
        assertThat(posted).isEmpty()

        advanceTimeBy(6 * min)
        runCurrent()
        val sent = posted.single()
        assertThat(sent.kind).isEqualTo("LISTEN")
        assertThat(sent.format).isEqualTo("AUDIOBOOK")
        assertThat(sent.durationSeconds).isEqualTo(180)
        assertThat(sent.startLocation).isEqualTo("0:00:00")
        assertThat(sent.endLocation).isEqualTo("0:03:00")
        assertThat(grimmoryReport(sent)!!.bookType).isEqualTo("AUDIOBOOK")
    }

    @Test
    fun `with Send reading time off nothing is recorded or sent`() = runTest {
        enabled.value = false
        val s = sessions()
        s.bookOpened(book(grim))
        advanceTimeBy(5 * min)
        s.bookClosed()
        s.playback(book(orbit, ContentFormat.AUDIOBOOK), true, null)
        advanceTimeBy(5 * min)
        s.playbackStopped()
        runCurrent()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `turning it off drops the session under way and those still waiting`() = runTest {
        answer = SendOutcome.UNREACHABLE
        val s = sessions()
        s.bookOpened(book(grim))
        advanceTimeBy(2 * min)
        s.bookClosed()
        runCurrent()
        assertThat(dao.rows).hasSize(1)

        s.bookOpened(book(orbit))
        advanceTimeBy(2 * min)
        enabled.value = false
        runCurrent()
        assertThat(dao.rows).isEmpty()

        // Turned back on, the book still open: what was read before isn't recorded.
        enabled.value = true
        runCurrent()
        s.bookClosed()
        runCurrent()
        assertThat(dao.rows).isEmpty()
    }
}
