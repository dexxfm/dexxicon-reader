package net.dexxicon.reader.core.data.sites

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.social.SocialVerb
import net.dexxicon.reader.core.serverapi.anilist.AniListActivity
import net.dexxicon.reader.core.serverapi.anilist.AniListEntry
import net.dexxicon.reader.core.serverapi.anilist.AniListEntryUpdate
import net.dexxicon.reader.core.serverapi.anilist.AniListFriendEntry
import net.dexxicon.reader.core.serverapi.anilist.AniListManga
import net.dexxicon.reader.core.serverapi.anilist.AniListStatus
import net.dexxicon.reader.core.serverapi.anilist.AniListUser
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import org.junit.Test

/** issue #603 — AniList sync rules (forward only, like MyAnimeList's), scores, matching and friends' lines. */
class AniListPlanTest {

    private fun entry(
        status: AniListStatus? = AniListStatus.CURRENT,
        score: Int = 0,
        chapters: Int = 0,
        volumes: Int = 0,
        lists: List<String> = emptyList(),
    ) = AniListEntry(1, 30002, status, score, chapters, volumes, lists, null)

    private fun manga(title: String, english: String? = null, authors: List<String> = listOf("Kentarou Miura"), synonyms: List<String> = emptyList()) =
        AniListManga(30002, 2, title, english, null, synonyms, 41, null, "MANGA", null, "https://anilist.co/manga/30002", authors)

    @Test
    fun statusesMapBothWays() {
        assertThat(AniListPlan.statusFor(MalStatus.READING)).isEqualTo(AniListStatus.CURRENT)
        assertThat(AniListPlan.statusFor(MalStatus.ON_HOLD)).isEqualTo(AniListStatus.PAUSED)
        assertThat(AniListPlan.statusFor(MalStatus.PLAN_TO_READ)).isEqualTo(AniListStatus.PLANNING)
        assertThat(AniListPlan.malStatusOf(AniListStatus.REPEATING)).isEqualTo(MalStatus.READING)
        assertThat(AniListPlan.malStatusOf(AniListStatus.PAUSED)).isEqualTo(MalStatus.ON_HOLD)
    }

    @Test
    fun anEntryOutOf100IsReadOutOf10() {
        val mal = AniListPlan.asMal(entry(score = 85, chapters = 48, volumes = 6))!!
        assertThat(mal.score).isEqualTo(9)
        assertThat(mal.chaptersRead).isEqualTo(48)
        assertThat(mal.volumesRead).isEqualTo(6)
        assertThat(AniListPlan.asMal(entry(score = 0))!!.score).isEqualTo(0)
        assertThat(AniListPlan.asMal(null)).isNull()
    }

    @Test
    fun aNewSeriesGoesOnWithItsStatusAndScoreRaw() {
        val update = AniListPlan.update(MalPushed(MalStatus.READING, score = 9, volumes = 5, chapters = null), current = null)
        assertThat(update).isEqualTo(AniListEntryUpdate(status = AniListStatus.CURRENT, scoreRaw = 90, progress = null, progressVolumes = 5))
    }

    @Test
    fun progressOnlyGoesForward() {
        val update = AniListPlan.update(MalPushed(MalStatus.READING, volumes = 3), entry(volumes = 6))
        assertThat(update).isNull()
        val more = AniListPlan.update(MalPushed(MalStatus.READING, volumes = 7), entry(volumes = 6))
        assertThat(more).isEqualTo(AniListEntryUpdate(progressVolumes = 7))
    }

    @Test
    fun completedIsNotPutBackAndRereadingStays() {
        assertThat(AniListPlan.update(MalPushed(MalStatus.READING), entry(status = AniListStatus.COMPLETED))).isNull()
        assertThat(AniListPlan.update(MalPushed(MalStatus.READING), entry(status = AniListStatus.REPEATING))).isNull()
        assertThat(AniListPlan.update(MalPushed(MalStatus.PLAN_TO_READ), entry(status = AniListStatus.CURRENT))).isNull()
    }

    @Test
    fun theSameScoreIsNotSentAgain() {
        assertThat(AniListPlan.update(MalPushed(MalStatus.READING, score = 9), entry(score = 90))).isNull()
        assertThat(AniListPlan.update(MalPushed(MalStatus.READING, score = 8), entry(score = 90)))
            .isEqualTo(AniListEntryUpdate(scoreRaw = 80))
    }

    @Test
    fun scoresShowInTheReadersFormat() {
        assertThat(AniListPlan.scoreText(90, "POINT_10")).isEqualTo("9")
        assertThat(AniListPlan.scoreText(85, "POINT_10_DECIMAL")).isEqualTo("8.5")
        assertThat(AniListPlan.scoreText(90, "POINT_100")).isEqualTo("90")
        assertThat(AniListPlan.scoreText(90, "POINT_5")).isEqualTo("5★")
        assertThat(AniListPlan.scoreText(70, "POINT_5")).isEqualTo("4★")
        assertThat(AniListPlan.scoreText(90, "POINT_3")).isEqualTo("Liked")
        assertThat(AniListPlan.scoreText(0, "POINT_10")).isNull()
        assertThat(AniListPlan.scoreText(90, null)).isEqualTo("9")
    }

    @Test
    fun theEndOfBookLineUsesAniListsWords() {
        val line = AniListPlan.endLine(MalPushed(MalStatus.COMPLETED, score = 9, volumes = 12, chapters = null), 12, "POINT_100")
        assertThat(line).isEqualTo("Completed · 12 of 12 volumes · score 90")
        assertThat(AniListPlan.endLine(MalPushed(), null, null)).isEqualTo("Nothing new to send")
    }

    @Test
    fun theFirstSearchHitWithTheSameTitleAndAuthorWins() {
        val hits = listOf(
            manga("Berserk: The Prototype"),
            manga("Berserk", authors = listOf("Someone Else")),
            manga("Beruseruku", english = "Berserk"),
        )
        assertThat(AniListPlan.best("Berserk", listOf("Kentarou Miura"), hits)?.title).isEqualTo("Beruseruku")
        assertThat(AniListPlan.best("Vagabond", emptyList(), hits)).isNull()
    }

    private fun friend(name: String, status: AniListStatus?, chapter: Int = 0) =
        AniListFriendEntry(AniListUser(name.length, name, null, null), 30002, status, 0, chapter, 0)

    @Test
    fun aTrendingRowSaysWhatTheBusiestGroupIsDoing() {
        val reading = listOf(friend("Kenji", AniListStatus.CURRENT, 112), friend("Mira", AniListStatus.REPEATING, 64), friend("Theo", AniListStatus.COMPLETED))
        assertThat(AniListFriendRules.line(reading)).isEqualTo("Kenji and Mira are reading it")
        assertThat(AniListFriendRules.line(listOf(friend("Kenji", AniListStatus.PLANNING)))).isEqualTo("Kenji plans to read it")
        assertThat(AniListFriendRules.line(emptyList())).isNull()
        assertThat(AniListFriendRules.names(listOf("A", "B", "C", "D", "E"))).isEqualTo("A, B and 3 others")
    }

    @Test
    fun aMangaPageSummarisesAndSaysWhereEachIs() {
        val all = listOf(friend("Kenji", AniListStatus.CURRENT, 112), friend("Mira", AniListStatus.CURRENT, 64), friend("Theo", AniListStatus.COMPLETED))
        assertThat(AniListFriendRules.summary(all)).isEqualTo("2 reading · 1 finished")
        assertThat(AniListFriendRules.what(all[0])).isEqualTo("is reading it · chapter 112")
        assertThat(AniListFriendRules.what(all[2])).isEqualTo("finished it")
    }

    private fun activity(status: String, progress: String?) =
        AniListActivity(1, AniListUser(7, "Kenji", null, null), status, progress, 1_796_697_213, null, manga("Sousou no Frieren"))

    @Test
    fun feedUpdatesReadLikeAniListsOwn() {
        assertThat(AniListFriendRules.verb(activity("read chapter", "110 - 112"))).isEqualTo(SocialVerb.READING to "read chapters 110–112")
        assertThat(AniListFriendRules.verb(activity("read chapter", "12"))).isEqualTo(SocialVerb.READING to "read chapter 12")
        assertThat(AniListFriendRules.verb(activity("plans to read", null))).isEqualTo(SocialVerb.WANTS to "plans to read")
        assertThat(AniListFriendRules.verb(activity("completed", null))).isEqualTo(SocialVerb.FINISHED to "completed")
        assertThat(AniListFriendRules.verb(activity("paused reading", "40"))).isEqualTo(SocialVerb.ON_HOLD to "paused")
    }

    @Test
    fun feedEntriesSortAndGroupByManga() {
        assertThat(AniListFriendRules.at(1_796_697_213)).startsWith("2026-")
        assertThat(AniListFriendRules.at(0)).isNull()
        assertThat(AniListFriendRules.bookKey(30002, 2)).isEqualTo("mal:2")
        assertThat(AniListFriendRules.bookKey(30002, null)).isEqualTo("al:30002")
    }
}
