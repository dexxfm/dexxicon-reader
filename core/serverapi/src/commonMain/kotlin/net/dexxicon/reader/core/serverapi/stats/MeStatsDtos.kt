package net.dexxicon.reader.core.serverapi.stats

import kotlinx.serialization.Serializable

// issue #535 — the shapes of the personal-stats routes Stats › Me reads, checked against
// BookOrbit 3.11.0 (`packages/types/src/user-statistics.ts`, `activity.ts`) and Grimmory's
// `UserStatsController` responses. Every field has a default so a missing one doesn't fail
// the card.

/** `ActivityOverviewResponse`, trimmed to what Me shows. */
@Serializable
data class BookOrbitActivityOverview(
    val snapshot: BookOrbitActivitySnapshot = BookOrbitActivitySnapshot(),
    val goal: BookOrbitActivityGoal? = null,
)

@Serializable
data class BookOrbitActivitySnapshot(val currentStreak: Int = 0, val longestStreak: Int = 0)

/** [goalBooks] is null when the user hasn't set a yearly goal. */
@Serializable
data class BookOrbitActivityGoal(
    val year: Int = 0,
    val goalBooks: Int? = null,
    val completedBooks: Int = 0,
)

/** `UserProgressFunnel` */
@Serializable
data class BookOrbitFunnel(
    val started: Int = 0,
    val reached25: Int = 0,
    val reached50: Int = 0,
    val reached75: Int = 0,
    val completed: Int = 0,
)

/** `UserProgressFunnelComparison`: [previous] is the same length of time just before. */
@Serializable
data class BookOrbitFunnelComparison(
    val days: Int = 0,
    val current: BookOrbitFunnel = BookOrbitFunnel(),
    val previous: BookOrbitFunnel? = null,
)

/** `UserCompletionLatencyBucket`: [maxDays] null for the open-ended last bucket. */
@Serializable
data class BookOrbitLatencyBucket(
    val label: String = "",
    val minDays: Int = 0,
    val maxDays: Int? = null,
    val count: Int = 0,
)

/** `UserCompletionLatencyDistribution` */
@Serializable
data class BookOrbitCompletionLatency(
    val totalCompletions: Int = 0,
    val medianDays: Double? = null,
    val buckets: List<BookOrbitLatencyBucket> = emptyList(),
)

/** `UserGenreReadingTimeItem` */
@Serializable
data class BookOrbitGenreTime(val genre: String = "", val readingSeconds: Long = 0)

/**
 * `UserReadingSessionTimelineItem`: [sessionId] is the same id the book's own session list
 * gives, [bookSource] a source bucket (`bookorbit`, `android`, `koreader`…).
 */
@Serializable
data class BookOrbitTimelineSession(
    val sessionId: Long = 0,
    val bookId: Long = 0,
    val bookTitle: String? = null,
    val bookSource: String? = null,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val durationSeconds: Long = 0,
)

/** `ReadingStreakResponse`: [last52Weeks] is every day of the last 365, oldest first. */
@Serializable
data class GrimmoryStreak(
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val totalReadingDays: Int = 0,
    val last52Weeks: List<GrimmoryStreakDay> = emptyList(),
)

@Serializable
data class GrimmoryStreakDay(val date: String = "", val active: Boolean = false)

/** `GenreStatisticsResponse` */
@Serializable
data class GrimmoryGenreTime(
    val genre: String? = null,
    val bookCount: Long = 0,
    val totalSessions: Long = 0,
    val totalDurationSeconds: Long = 0,
)

/** `BookDistributionsResponse`; ratings are the user's own, 1–5. */
@Serializable
data class GrimmoryBookDistributions(
    val ratingDistribution: List<GrimmoryRatingBucket> = emptyList(),
)

@Serializable
data class GrimmoryRatingBucket(val rating: Int = 0, val count: Long = 0)

/** `PageTurnerScoreResponse`: [gripScore] 0–100. */
@Serializable
data class GrimmoryPageTurner(
    val bookId: Long = 0,
    val bookTitle: String? = null,
    val gripScore: Int = 0,
    val totalSessions: Long = 0,
    val avgSessionDurationSeconds: Double = 0.0,
)
