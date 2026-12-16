package net.dexxicon.reader.shared.reader.lookup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale
import net.dexxicon.reader.core.data.lookup.LanguageChoice

/** issue #619 — the phone's language, voice and clipboard for the look-up sheet. */
class AndroidLookUpDevice(private val context: Context) : LookUpDevice {
    private var speech: TextToSpeech? = null
    private var ready = false

    /** Asked for before the speech engine was up: said as soon as it is. */
    private var waiting: Pair<String, String?>? = null

    override fun language(): String = LanguageChoice.base(Locale.getDefault().toLanguageTag()) ?: "en"

    override fun languageName(code: String): String =
        Locale.forLanguageTag(code).displayLanguage.ifBlank { code }.replaceFirstChar { it.titlecase(Locale.getDefault()) }

    override fun speak(text: String, language: String?) {
        if (ready) {
            say(text, language)
            return
        }
        waiting = text to language
        if (speech != null) return
        speech = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            val next = waiting
            waiting = null
            if (ready && next != null) say(next.first, next.second)
        }
    }

    private fun say(text: String, language: String?) {
        val engine = speech ?: return
        val locale = Locale.forLanguageTag(language ?: language())
        // A voice in the wrong language is worse than the engine's own.
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.setLanguage(locale)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "look-up")
    }

    override fun stopSpeaking() {
        waiting = null
        speech?.shutdown()
        speech = null
        ready = false
    }

    override fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Translation", text))
    }
}
