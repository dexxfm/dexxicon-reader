package net.dexxicon.reader.feature.reader.epub

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudVoice

/**
 * issue #757 — the phone's text-to-speech voices, with what Readium's list leaves out: whether
 * each one is downloaded. Android's engine takes a voice that isn't without an error and reads
 * with its default one, which is how picking a voice seemed to do nothing.
 *
 * issue #764 — from the phone's preferred speech engine (Samsung's own on Galaxy phones, often),
 * the one Readium speaks with: it's asked again each time, and when it's been changed in the
 * phone's settings it's the new one that's listed.
 */
internal class PhoneVoices(private val context: Context) {
    private val mutex = Mutex()
    private var engine: TextToSpeech? = null

    /** The package of the engine the voices are from, "com.samsung.SMT"; null until connected. */
    @Volatile
    var engineName: String? = null
        private set

    /** Its name as the phone gives it, "Samsung text-to-speech engine". */
    @Volatile
    var engineLabel: String? = null
        private set

    /**
     * issue #773 — the phone's preferred engine when it's closed to other apps (Samsung's, on
     * Samsung phones), so [engineName] is the one Android gave the app instead; else null.
     */
    @Volatile
    var blockedName: String? = null
        private set

    @Volatile
    var blockedLabel: String? = null
        private set

    /** The voices last listed: only these are ever asked for (issue #764). */
    @Volatile
    var listed: List<ReadAloudVoice> = emptyList()
        private set

    private suspend fun connect(): TextToSpeech? = mutex.withLock {
        engine?.let { tts ->
            // Read from the phone's settings each time it's asked.
            val preferred = runCatching { tts.defaultEngine }.getOrNull()
            if (preferred == null || preferred == engineName || preferred == blockedName) return@withLock tts
            Logger.i("ReadAloud", "The phone's speech engine is now $preferred, not $engineName")
            tts.shutdown()
            engine = null
        }
        val ready = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        if (!ready.await()) {
            tts.shutdown()
            return@withLock null
        }
        engine = tts
        val inUse = inUse(tts)
        engineName = inUse.name
        engineLabel = inUse.label
        blockedName = inUse.blockedName
        blockedLabel = inUse.blockedLabel
        if (inUse.blockedName != null) {
            Logger.i("ReadAloud", "The phone's speech engine ${inUse.blockedName} is closed to other apps: using ${inUse.name}")
        }
        tts
    }

    /** Every voice the engine lists; empty when it can't be reached. */
    suspend fun list(): List<ReadAloudVoice> {
        val tts = connect() ?: return emptyList()
        return withContext(Dispatchers.Default) { voicesOf(tts).map(::voiceOf) }.also { listed = it }
    }

    /** Asks the engine for voice [id] and waits for its download; false when it didn't come. */
    suspend fun download(id: String): Boolean {
        val tts = connect() ?: return false
        val voice = withContext(Dispatchers.Default) { voicesOf(tts).firstOrNull { it.name == id } } ?: return false
        // Choosing it is what starts the download (Voice.KEY_FEATURE_NOT_INSTALLED).
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS) return false
        repeat(DOWNLOAD_CHECKS) {
            delay(CHECK_EVERY_MS)
            if (withContext(Dispatchers.Default) { voicesOf(tts).any { it.name == id && it.installed } }) return true
        }
        Logger.w("ReadAloud", "Voice $id wasn't downloaded in time")
        return false
    }

    /** issue #773 — which engine Android really connected [tts] to. */
    private fun inUse(tts: TextToSpeech): EngineInUse {
        val preferred = runCatching { tts.defaultEngine }.getOrNull()
        val pm = context.packageManager
        val engines = runCatching { tts.engines }.getOrNull().orEmpty().map { info ->
            SpeechEngine(info.name, info.label, usable = info.name == context.packageName || isOpen(pm, info.name))
        }
        val found = SpeechEngines.inUse(preferred, engines)
        // A preferred engine the app can't see has no label in the engine list.
        val blocked = found.blockedName
        if (blocked == null || found.blockedLabel != null) return found
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(blocked, 0)).toString() }.getOrNull()
        return found.copy(blockedLabel = label)
    }

    private fun isOpen(pm: PackageManager, name: String): Boolean = runCatching {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(name)
        pm.queryIntentServices(intent, 0).any { it.serviceInfo?.exported == true }
    }.getOrDefault(false)

    fun close() {
        engine?.shutdown()
        engine = null
        listed = emptyList()
    }

    private companion object {
        const val CHECK_EVERY_MS = 2_000L
        const val DOWNLOAD_CHECKS = 90

        /** The voice for a language alone: whichever the phone's settings use for it. */
        const val PHONE_DEFAULT = "legacySetLanguageVoice"

        // Some engines throw instead of answering.
        fun voicesOf(tts: TextToSpeech): Set<Voice> = runCatching { tts.voices }.getOrNull().orEmpty()

        val Voice.installed: Boolean
            get() = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

        fun voiceOf(voice: Voice): ReadAloudVoice {
            val code = voice.locale.toLanguageTag()
            val phoneDefault = PHONE_DEFAULT in voice.features.orEmpty()
            return ReadAloudVoice(
                id = voice.name,
                language = code,
                languageName = voice.locale.getDisplayName(Locale.getDefault()).ifBlank { code },
                name = "Phone's default".takeIf { phoneDefault },
                quality = when {
                    voice.isNetworkConnectionRequired && voice.quality >= Voice.QUALITY_HIGH -> "Best quality"
                    voice.quality > Voice.QUALITY_HIGH -> "Higher quality"
                    else -> null
                },
                rank = (voice.quality / 100 - 1).coerceIn(0, 4),
                needsInternet = voice.isNetworkConnectionRequired,
                installed = voice.installed,
                phoneDefault = phoneDefault,
            )
        }
    }
}
