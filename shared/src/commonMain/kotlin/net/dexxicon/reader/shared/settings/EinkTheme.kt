package net.dexxicon.reader.shared.settings

import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore

/**
 * issue #613 — sets the app's theme. Choosing E-ink also switches the reader to the E-ink
 * page theme and Instant page turns; leaving it puts back what the reader had before.
 */
suspend fun applyAppTheme(app: AppPreferencesStore, reader: ReaderPreferencesStore, theme: AppTheme) {
    app.setTheme(theme)
    reader.update { if (theme == AppTheme.EINK) it.withAppEink() else it.withoutAppEink() }
}

/**
 * issue #613 — on a known e-ink device, the first time the app opens there, E-ink is turned on
 * for the whole app. It never overrides a theme the user has picked, and it asks only once.
 * Returns whether it turned E-ink on.
 */
suspend fun applyEinkDeviceDefault(
    app: AppPreferencesStore,
    reader: ReaderPreferencesStore,
    isEinkDevice: Boolean,
): Boolean {
    if (!isEinkDevice || !app.takeEinkDeviceCheck()) return false
    applyAppTheme(app, reader, AppTheme.EINK)
    return true
}

/**
 * issue #613 — the e-ink Android devices the app recognises, by the maker or brand Android
 * reports (`Build.MANUFACTURER` / `Build.BRAND`) or, for the few sold under a phone maker's
 * name, by model. Kept short on purpose: a false match would switch a colour phone to E-ink,
 * so only makers who sell nothing but e-ink devices are on it. Hisense's e-ink phones (A5, A7,
 * A9) report model codes shared with its LCD phones, so they're left to the user's own choice.
 */
object EinkDevices {
    /** Makers and brands whose Android devices all have e-ink screens. */
    private val makers = setOf(
        "onyx", // Boox
        "boox",
        "bigme",
        "meebook",
        "boyue", // Likebook
        "likebook",
        "pocketbook",
        "moaan", // InkPalm
        "mobiscribe",
        "supernote", // Ratta
        "ratta",
    )

    /** Model names that are e-ink whoever the maker is. */
    private val models = listOf("inkpalm")

    fun matches(manufacturer: String?, brand: String?, model: String?): Boolean {
        val names = listOfNotNull(manufacturer, brand).map { it.trim().lowercase() }
        if (names.any { it in makers }) return true
        val m = model?.lowercase().orEmpty()
        return models.any { it in m }
    }
}
