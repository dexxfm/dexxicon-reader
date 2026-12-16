package net.dexxicon.reader.core.data.lookup

/** Whose translation it is, which the sheet says under it. */
enum class TranslatorName(val label: String) { GOOGLE("Google"), APPLE("Apple") }

sealed interface TranslateResult {
    data class Done(val text: String) : TranslateResult

    /** The phone can do this pair once it has downloaded [languages]. */
    data class NeedsDownload(val languages: List<String>) : TranslateResult

    /** The phone can't translate [language] at all. */
    data class Unsupported(val language: String) : TranslateResult

    /** The download failed, or the translation did. */
    data class Failed(val failure: LookUpFailure) : TranslateResult
}

/**
 * issue #619 — the phone's own translation: Google's ML Kit on Android, Apple's on iOS 18 and
 * later. Languages are base codes ("fr"). The text stays on the phone with either.
 */
interface Translator {
    val name: TranslatorName

    /** Every language it can translate; empty when this phone has no translation. */
    suspend fun languages(): List<String>

    /**
     * Translates [text]. With [download] false, a pair whose languages aren't on the phone
     * answers [TranslateResult.NeedsDownload]; with it true they're downloaded first.
     */
    suspend fun translate(text: String, from: String, to: String, download: Boolean): TranslateResult

    /** The languages on the phone that can be removed here; null when the phone's own settings do that. */
    suspend fun downloaded(): List<String>?

    /** Null once [language] is on the phone, or why it isn't. */
    suspend fun download(language: String): LookUpFailure?

    suspend fun remove(language: String)
}
