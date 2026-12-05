package net.dexxicon.reader.core.data.sync.sessions

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

class ReadingSessionOutboxTest {
    private val orbit = Server(id = "orbit", displayName = "Orbit", baseUrl = "http://127.0.0.1:3001", type = ServerType.BOOKORBIT)
    private val grim = Server(id = "grim", displayName = "Grim", baseUrl = "http://127.0.0.1:6060", type = ServerType.GRIMMORY)
    private val komga = Server(id = "komga", displayName = "Komga", baseUrl = "http://127.0.0.1:25600", type = ServerType.KOMGA)

    private val dao = FakeReadingSessionDao()
    private val servers = mutableMapOf(orbit.id to orbit, grim.id to grim, komga.id to komga)
    private val posted = mutableListOf<Pair<String, ReadingSessionEntity>>()
    private var answer: (Server, ReadingSessionEntity) -> SendOutcome = { _, _ -> SendOutcome.SENT }
    private var sending = true

    private fun outbox(token: String = "this-run") = ReadingSessionOutbox(
        dao = dao,
        servers = { servers[it] },
        poster = { server, row ->
            posted += server.id to row
            answer(server, row)
        },
        sendingEnabled = { sending },
        clock = { 0L },
        processToken = token,
        log = {},
    )

    private fun session(
        id: String,
        server: Server,
        seconds: Int,
        closed: Boolean,
        startedAt: Long = 0L,
    ) = RecordedSession(
        id = id,
        book = SessionBook(server.id, "42", ContentFormat.EPUB),
        kind = SessionKind.READ,
        startedAt = startedAt,
        endedAt = startedAt + seconds * 1_000L,
        activeMs = seconds * 1_000L,
        start = SessionPoint(0.1, "a"),
        end = SessionPoint(0.2, "b"),
        closed = closed,
    )

    @Test
    fun `a finished session is sent once and then gone`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 120, closed = true))
        box.flush()
        box.flush()
        assertThat(posted.map { it.second.id }).containsExactly("g1")
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `Grimmory never gets an open session, only the finished one`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = false))
        box.flush()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).containsKey("g1")

        box.save(session("g1", grim, 90, closed = true))
        box.flush()
        assertThat(posted.map { it.second.durationSeconds }).containsExactly(90)
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `BookOrbit gets checkpoints as they grow, under one session id, then the finished one`() = runTest {
        val box = outbox()
        box.save(session("b1", orbit, 60, closed = false))
        box.flush()
        assertThat(dao.rows["b1"]!!.sentSeconds).isEqualTo(60)

        // Nothing new: not sent again.
        box.flush()
        assertThat(posted).hasSize(1)

        box.save(session("b1", orbit, 120, closed = false))
        assertThat(dao.rows["b1"]!!.sentSeconds).isEqualTo(60)
        box.flush()
        box.save(session("b1", orbit, 150, closed = true))
        box.flush()

        assertThat(posted.map { it.second.id }.toSet()).containsExactly("b1")
        assertThat(posted.map { it.second.durationSeconds }).containsExactly(60, 120, 150).inOrder()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `a finished BookOrbit session it already has in full isn't sent again`() = runTest {
        val box = outbox()
        box.save(session("b1", orbit, 120, closed = false))
        box.flush()
        box.save(session("b1", orbit, 120, closed = true))
        box.flush()
        assertThat(posted).hasSize(1)
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `no answer keeps the session and stops asking that server for now`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true, startedAt = 0L))
        box.save(session("g2", grim, 60, closed = true, startedAt = 1L))
        box.save(session("b1", orbit, 60, closed = true, startedAt = 2L))
        answer = { server, _ -> if (server.id == grim.id) SendOutcome.UNREACHABLE else SendOutcome.SENT }
        box.flush()

        assertThat(posted.map { it.second.id }).containsExactly("g1", "b1").inOrder()
        assertThat(dao.rows.keys).containsExactly("g1", "g2")
        assertThat(dao.rows["g1"]!!.attempts).isEqualTo(0)

        answer = { _, _ -> SendOutcome.SENT }
        box.flush()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `signed out keeps the session without counting a try`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        answer = { _, _ -> SendOutcome.SIGNED_OUT }
        repeat(MAX_SEND_ATTEMPTS + 2) { box.flush() }
        assertThat(dao.rows["g1"]!!.attempts).isEqualTo(0)
    }

    @Test
    fun `a refused session is dropped`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        answer = { _, _ -> SendOutcome.REJECTED }
        box.flush()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `server errors are retried up to the cap, then the session is dropped`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        answer = { _, _ -> SendOutcome.FAILED }
        repeat(MAX_SEND_ATTEMPTS - 1) { box.flush() }
        assertThat(dao.rows["g1"]!!.attempts).isEqualTo(MAX_SEND_ATTEMPTS - 1)
        box.flush()
        assertThat(dao.rows).isEmpty()
        assertThat(posted).hasSize(MAX_SEND_ATTEMPTS)
    }

    @Test
    fun `a newer save keeps what was sent and the tries so far`() = runTest {
        val box = outbox()
        box.save(session("b1", orbit, 60, closed = false))
        box.flush()
        answer = { _, _ -> SendOutcome.FAILED }
        box.save(session("b1", orbit, 90, closed = false))
        box.flush()
        box.save(session("b1", orbit, 120, closed = false))
        assertThat(dao.rows["b1"]!!.sentSeconds).isEqualTo(60)
        assertThat(dao.rows["b1"]!!.attempts).isEqualTo(1)
    }

    @Test
    fun `nothing is sent while sending is off`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        sending = false
        box.flush()
        assertThat(posted).isEmpty()
        assertThat(dao.rows).containsKey("g1")
    }

    @Test
    fun `discarding forgets everything waiting`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        box.save(session("b1", orbit, 60, closed = false))
        box.discardAll()
        assertThat(dao.rows).isEmpty()
    }

    @Test
    fun `a turned-off server keeps its sessions, a removed one loses them, others record nothing`() = runTest {
        val box = outbox()
        box.save(session("g1", grim, 60, closed = true))
        box.save(session("k1", komga, 60, closed = true))
        box.save(session("b1", orbit, 60, closed = true))
        servers[grim.id] = grim.copy(enabled = false)
        servers.remove(orbit.id)
        box.flush()
        assertThat(posted).isEmpty()
        assertThat(dao.rows.keys).containsExactly("g1")
    }

    @Test
    fun `sessions an earlier run left open are closed, this run's are left alone`() = runTest {
        outbox(token = "old-run").save(session("old", grim, 60, closed = false))
        val box = outbox(token = "this-run")
        box.save(session("mine", grim, 60, closed = false))
        box.closeLeftOpen()
        assertThat(dao.rows["old"]!!.closed).isTrue()
        assertThat(dao.rows["mine"]!!.closed).isFalse()

        box.flush()
        assertThat(posted.map { it.second.id }).containsExactly("old")
    }
}
