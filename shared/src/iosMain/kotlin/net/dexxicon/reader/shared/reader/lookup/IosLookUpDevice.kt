package net.dexxicon.reader.shared.reader.lookup

import kotlinx.cinterop.ExperimentalForeignApi
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.currentLocale
import platform.Foundation.localizedStringForLanguageCode
import platform.Foundation.preferredLanguages
import platform.UIKit.UIPasteboard

/** issue #619 — the phone's language, voice and clipboard for the look-up sheet. */
internal object IosLookUpDevice : LookUpDevice {
    // Its own audio session, so an audiobook that's playing only dips for the word.
    private val speech by lazy { AVSpeechSynthesizer().apply { usesApplicationAudioSession = false } }

    override fun language(): String = LanguageChoice.base(NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"

    override fun languageName(code: String): String =
        (NSLocale.currentLocale.localizedStringForLanguageCode(code) ?: code).replaceFirstChar { it.uppercase() }

    override fun speak(text: String, language: String?) {
        stopSpeaking()
        val utterance = AVSpeechUtterance(string = text)
        // Null, where the phone has no voice for the language, is the phone's own voice.
        utterance.voice = AVSpeechSynthesisVoice.voiceWithLanguage(language ?: language())
        speech.speakUtterance(utterance)
    }

    override fun stopSpeaking() {
        if (speech.speaking) speech.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
    }

    override fun copy(text: String) {
        UIPasteboard.generalPasteboard.string = text
    }
}

/** Where the English dictionary goes: with the app's files, but not in an iCloud backup of the phone. */
@OptIn(ExperimentalForeignApi::class)
internal fun dictionaryDirectory(): String {
    val files = NSFileManager.defaultManager
    val support = requireNotNull(files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL)
    val path = requireNotNull(support.path) + "/dictionary"
    if (!files.fileExistsAtPath(path)) {
        files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    }
    return path
}
