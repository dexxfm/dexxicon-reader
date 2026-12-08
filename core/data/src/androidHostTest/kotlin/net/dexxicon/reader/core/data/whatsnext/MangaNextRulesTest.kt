package net.dexxicon.reader.core.data.whatsnext

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.MangaSource
import net.dexxicon.reader.core.serverapi.anilist.AniListCredit
import net.dexxicon.reader.core.serverapi.anilist.AniListNextMedia
import net.dexxicon.reader.core.serverapi.anilist.AniListTag
import org.junit.Test

/** issue #608 — numbers and names from MyAnimeList and AniList for Berserk, read on 8 Dec 2026. */
class MangaNextRulesTest {

    private fun mal(id: Int, title: String, votes: Int, novel: Boolean = false) =
        MangaPick(malId = id, aniListId = null, title = title, coverUrl = "mal/$id", author = null, novel = novel, malVotes = votes, webUrl = "mal/$id")

    private fun al(id: Int, malId: Int?, title: String, votes: Int, novel: Boolean = false, read: Boolean = false) =
        MangaPick(malId = malId, aniListId = id, title = title, coverUrl = "al/$id", author = "a$id", novel = novel, aniListVotes = votes, webUrl = "al/$id", read = read)

    private val fromMal = listOf(mal(583, "Claymore", 43), mal(656, "Vagabond", 43), mal(642, "Vinland Saga", 29), mal(23390, "Shingeki no Kyojin", 15))
    private val fromAniList = listOf(
        al(30642, 642, "Vinland Saga", 1626),
        al(30656, 656, "Vagabond", 1477),
        al(30583, 583, "CLAYMORE", 603),
        al(46765, 16765, "Kingdom", 422),
        al(99999, null, "Only on AniList", 5),
    )

    @Test
    fun `combined puts series both sites recommend first, then by votes on both`() {
        val picks = MangaNextRules.combine(fromMal, fromAniList, MangaSource.COMBINED)
        assertThat(picks.map { it.title }).containsExactly(
            "Vinland Saga", "Vagabond", "Claymore", "Kingdom", "Shingeki no Kyojin", "Only on AniList",
        ).inOrder()
        val vinland = picks.first()
        assertThat(vinland.malVotes).isEqualTo(29)
        assertThat(vinland.aniListVotes).isEqualTo(1626)
        assertThat(vinland.aniListId).isEqualTo(30642)
        // MyAnimeList's title and cover win; AniList fills what MyAnimeList lacks.
        assertThat(picks[2].title).isEqualTo("Claymore")
        assertThat(picks[2].author).isEqualTo("a30583")
    }

    @Test
    fun `combined keeps a series you read on AniList marked read`() {
        val picks = MangaNextRules.combine(listOf(mal(642, "Vinland Saga", 29)), listOf(al(30642, 642, "Vinland Saga", 1626, read = true)), MangaSource.COMBINED)
        assertThat(picks.single().read).isTrue()
    }

    @Test
    fun `best match keeps only the site with more votes for this series`() {
        assertThat(MangaNextRules.combine(fromMal, fromAniList, MangaSource.BEST_MATCH).map { it.aniListId }).doesNotContain(null)
        val quietAniList = listOf(al(1, 642, "Vinland Saga", 3))
        assertThat(MangaNextRules.combine(fromMal, quietAniList, MangaSource.BEST_MATCH).map { it.title })
            .containsExactly("Claymore", "Vagabond", "Vinland Saga", "Shingeki no Kyojin").inOrder()
        // Nothing from MyAnimeList: AniList's, whatever the count.
        assertThat(MangaNextRules.combine(emptyList(), quietAniList, MangaSource.BEST_MATCH)).hasSize(1)
    }

    @Test
    fun `one site only`() {
        assertThat(MangaNextRules.combine(fromMal, fromAniList, MangaSource.MYANIMELIST).all { it.aniListVotes == 0 }).isTrue()
        assertThat(MangaNextRules.combine(fromMal, fromAniList, MangaSource.ANILIST).map { it.title }.first()).isEqualTo("Vinland Saga")
        assertThat(MangaNextRules.combine(fromMal, fromAniList, MangaSource.ANILIST).all { it.malVotes == 0 }).isTrue()
    }

    @Test
    fun `labels say which site each came from`() {
        val picks = MangaNextRules.combine(fromMal, fromAniList, MangaSource.COMBINED)
        assertThat(MangaNextRules.sourceLabel(picks)).isEqualTo("MyAnimeList + AniList")
        assertThat(MangaNextRules.sourceLabel(fromMal)).isEqualTo("MyAnimeList")
        assertThat(MangaNextRules.sourceLabel(fromAniList)).isEqualTo("AniList")
        assertThat(MangaNextRules.pickNote(picks.first())).isEqualTo("MAL · AniList")
        assertThat(MangaNextRules.pickNote(picks.first { it.title == "Kingdom" })).isEqualTo("AniList")
        assertThat(MangaNextRules.pickNote(picks.first { it.title == "Shingeki no Kyojin" })).isEqualTo("MyAnimeList")
    }

    @Test
    fun `the genre shelf leaves out what the Like shelf already shows`() {
        val like = MangaNextRules.combine(fromMal, fromAniList, MangaSource.COMBINED).take(3)
        val genre = listOf(al(30583, 583, "CLAYMORE", 0), al(1, null, "Dorohedoro", 0), mal(656, "Vagabond", 0))
        assertThat(MangaNextRules.notOn(genre, like).map { it.title }).containsExactly("Dorohedoro")
    }

    @Test
    fun `same kind keeps novels to novels and manga to manga`() {
        val mixed = listOf(mal(1, "Manga", 5), mal(2, "Light novel", 4, novel = true))
        assertThat(MangaNextRules.sameKind(mixed, novel = false).map { it.title }).containsExactly("Manga")
        assertThat(MangaNextRules.sameKind(mixed, novel = true).map { it.title }).containsExactly("Light novel")
        assertThat(MangaNextRules.isNovel("light_novel")).isTrue()
        assertThat(MangaNextRules.isNovel("manhwa")).isFalse()
        assertThat(MangaNextRules.isNovelFormat("NOVEL")).isTrue()
    }

    @Test
    fun `the genre shelf takes a telling genre and the best tag that isn't a spoiler, readership or cast`() {
        val tags = listOf(
            AniListTag("Seinen", 95, "Demographic", false),
            AniListTag("Male Protagonist", 94, "Cast-Main Cast", false),
            AniListTag("Cosmic Horror", 98, "Theme-Other", true),
            AniListTag("Tragedy", 97, "Theme-Drama", false),
            AniListTag("Revenge", 94, "Theme-Drama", false),
        )
        val genres = listOf("Action", "Adventure", "Drama", "Fantasy", "Horror", "Psychological")
        assertThat(MangaNextRules.genreAndTag(genres, tags)).isEqualTo("Fantasy" to "Tragedy")
        assertThat(MangaNextRules.genreTitle("Fantasy", "Tragedy")).isEqualTo("Fantasy · Tragedy")
        // Only broad genres: the first; no usable tag: the genre alone.
        assertThat(MangaNextRules.genreAndTag(listOf("Action", "Comedy"), listOf(AniListTag("Low", 40, "Theme-Other", false))))
            .isEqualTo("Action" to null)
        assertThat(MangaNextRules.genreTitle("Action", null)).isEqualTo("Action")
        assertThat(MangaNextRules.genreAndTag(emptyList(), tags)).isNull()
    }

    private fun media(id: Int, title: String, format: String = "MANGA") =
        AniListNextMedia(id, null, title, format, "JP", null, "https://anilist.co/manga/$id", null)

    private val miura = AniListCredit(
        "Kentarou Miura", "Story & Art (vols 1-41)",
        listOf(
            media(30002, "Berserk") to "Story & Art (vols 1-41)",
            media(1, "Hajime no Ippo") to "Assistant",
            media(2, "BERSERK THE PROTOTYPE", "ONE_SHOT") to "Story & Art",
            media(3, "Giganto Machia") to "Story & Art",
            media(4, "Duranki") to "Story",
            media(4, "Duranki") to "Producer",
            media(5, "Ourou") to "Art",
        ),
    )
    private val translator = AniListCredit("Someone", "Translator (Portuguese)", listOf(media(9, "ONE PIECE") to "Translator (Portuguese)"))

    @Test
    fun `the writer's other manga leave out itself, one-shots and jobs that aren't making it`() {
        assertThat(MangaNextRules.writer(listOf(translator, miura))).isEqualTo(miura)
        val works = MangaNextRules.works(miura, selfId = 30002)
        assertThat(works.map { it.first.title to it.second }).containsExactly(
            "Giganto Machia" to "Story & Art",
            "Duranki" to "Story",
            "Ourou" to "Art",
        ).inOrder()
    }

    @Test
    fun `the artist shelf is for someone other than the writer`() {
        assertThat(MangaNextRules.artist(listOf(miura))).isNull()
        val artist = AniListCredit("Takeshi Obata", "Art", emptyList())
        val writer = AniListCredit("Tsugumi Ohba", "Story", emptyList())
        assertThat(MangaNextRules.artist(listOf(writer, artist))).isEqualTo(artist)
        assertThat(MangaNextRules.writer(listOf(artist, writer))).isEqualTo(writer)
    }

    @Test
    fun `the row past your servers names the volumes left`() {
        assertThat(MangaNextRules.restTitle(14, null)).isEqualTo("Volume 14 and on")
        assertThat(MangaNextRules.restTitle(14, 42)).isEqualTo("Volumes 14 to 42")
        assertThat(MangaNextRules.restTitle(42, 42)).isEqualTo("Volume 42")
        assertThat(MangaNextRules.restTitle(43, 42)).isNull()
        assertThat(MangaNextRules.restNote(true, "AniList")).isEqualTo("Not on your servers · still coming out, says AniList")
        assertThat(MangaNextRules.restNote(false, "MyAnimeList")).isEqualTo("Not on your servers · on MyAnimeList")
    }
}
