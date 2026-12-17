package net.dexxicon.reader.feature.reader.epub

/** issue #773 — one of the phone's speech engines, as the app can see it. */
internal data class SpeechEngine(val name: String, val label: String?, val usable: Boolean)

/** issue #773 — the engine read aloud really speaks with, and the preferred one it can't have. */
internal data class EngineInUse(
    val name: String?,
    val label: String?,
    /** The phone's preferred engine when it's closed to other apps; null when it's the one in use. */
    val blockedName: String? = null,
    val blockedLabel: String? = null,
)

internal object SpeechEngines {
    /**
     * issue #773 — Samsung's phones keep Samsung's own speech engine for Samsung's apps: when it's
     * the phone's preferred one, Android connects every other app to the best engine open to
     * them instead (Google's), without an error. [engines] are in the phone's order, best first;
     * an engine is usable when the app may connect to it. A preferred engine the app can't see
     * at all counts as closed too.
     */
    fun inUse(preferred: String?, engines: List<SpeechEngine>): EngineInUse {
        val chosen = engines.firstOrNull { it.name == preferred }
        if (preferred == null || chosen?.usable == true) return EngineInUse(preferred, chosen?.label)
        val fallback = engines.firstOrNull { it.usable } ?: return EngineInUse(preferred, chosen?.label)
        return EngineInUse(fallback.name, fallback.label, blockedName = preferred, blockedLabel = chosen?.label)
    }
}
