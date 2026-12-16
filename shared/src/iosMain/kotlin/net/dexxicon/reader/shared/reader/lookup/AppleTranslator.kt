package net.dexxicon.reader.shared.reader.lookup

import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.TranslateResult
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.data.lookup.TranslatorName
import platform.UIKit.UIDevice

/**
 * issue #619 — Apple's translation, which only Swift can reach. Swift hands these over when the
 * app starts (`AppleTranslation.swift`); each answers through `done`.
 */
class AppleTranslationCalls(
    /** Every language Apple translates, as it writes them ("pt-BR"). */
    val languages: (done: (List<String>) -> Unit) -> Unit,
    /** Whether a pair can be translated, and the languages the phone still has to download for it. */
    val check: (from: String, to: String, done: (supported: Boolean, missing: List<String>) -> Unit) -> Unit,
    /** The translation, after the phone has asked to download what's missing; null when that or the translation failed. */
    val translate: (text: String, from: String, to: String, done: (String?) -> Unit) -> Unit,
)

private var calls: AppleTranslationCalls? = null

fun setAppleTranslation(apple: AppleTranslationCalls) {
    calls = apple
}

/** [Translator] over Apple's: its languages belong to the phone, whose Settings list and remove them. */
internal object AppleTranslator : Translator {
    /** Null before iOS 18, where an app can't ask for a translation: Apple's own menu item stays there. */
    fun forThisPhone(): Translator? =
        takeIf { (UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull() ?: 0) >= 18 }

    override val name = TranslatorName.APPLE

    override suspend fun languages(): List<String> =
        ask<List<String>>(QUICK_MS) { apple, answer -> apple.languages { answer.give(it) } }
            .orEmpty().mapNotNull(LanguageChoice::base).distinct()

    override suspend fun translate(text: String, from: String, to: String, download: Boolean): TranslateResult {
        val (supported, missing) = ask<Pair<Boolean, List<String>>>(QUICK_MS) { apple, answer ->
            apple.check(from, to) { supported, missing -> answer.give(supported to missing) }
        } ?: return TranslateResult.Failed(LookUpFailure.UNAVAILABLE)
        if (!supported) return TranslateResult.Unsupported(if (from == "en") to else from)
        if (missing.isNotEmpty() && !download) return TranslateResult.NeedsDownload(missing)
        // Apple's own sheet asks about the download and shows it: that takes as long as it takes.
        val limit = if (missing.isEmpty()) TRANSLATE_MS else DOWNLOAD_MS
        return ask<String?>(limit) { apple, answer -> apple.translate(text, from, to) { answer.give(it) } }
            ?.let { TranslateResult.Done(it) } ?: TranslateResult.Failed(LookUpFailure.UNAVAILABLE)
    }

    override suspend fun downloaded(): List<String>? = null
    override suspend fun download(language: String): LookUpFailure? = LookUpFailure.UNAVAILABLE
    override suspend fun remove(language: String) = Unit

    /** Null when Apple never answers, as in the simulator. */
    private suspend fun <T> ask(limitMs: Long, call: (AppleTranslationCalls, CancellableContinuation<T>) -> Unit): T? {
        val apple = calls ?: return null
        return withContext(Dispatchers.Main) {
            withTimeoutOrNull(limitMs) { suspendCancellableCoroutine { call(apple, it) } }
        }
    }

    private fun <T> CancellableContinuation<T>.give(value: T) {
        if (isActive) resume(value)
    }

    private const val QUICK_MS = 10_000L
    private const val TRANSLATE_MS = 30_000L
    private const val DOWNLOAD_MS = 600_000L
}
