package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.first

/** issue #628 — one saved setting, by its type, as it goes into a backup and comes back out. */
sealed interface PrefValue {
    data class Bool(val value: Boolean) : PrefValue
    data class IntValue(val value: Int) : PrefValue
    data class LongValue(val value: Long) : PrefValue
    data class FloatValue(val value: Float) : PrefValue
    data class DoubleValue(val value: Double) : PrefValue
    data class Text(val value: String) : PrefValue
    data class TextSet(val value: Set<String>) : PrefValue
}

/**
 * issue #628 — a settings file whose values go into a backup. [backupName] names it in the
 * backup, so a backup made on Android restores on iOS and the other way round.
 *
 * [importFromBackup] with `replace = false` (Merge) only fills in what this device hasn't set;
 * with `replace = true` the file ends up holding exactly what the backup has. Either way, the
 * values that only make sense on one device (a folder picked on this phone, when the review
 * prompt last showed) are left alone and never exported.
 */
interface BackupPrefsSection {
    val backupName: String
    suspend fun exportForBackup(): Map<String, PrefValue>
    suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean)
}

internal suspend fun DataStore<Preferences>.exportPrefs(deviceOnly: (String) -> Boolean): Map<String, PrefValue> =
    data.first().asMap().mapNotNull { (key, value) ->
        if (deviceOnly(key.name)) null else prefValueOf(value)?.let { key.name to it }
    }.toMap()

internal suspend fun DataStore<Preferences>.importPrefs(
    values: Map<String, PrefValue>,
    replace: Boolean,
    deviceOnly: (String) -> Boolean,
) {
    edit { prefs ->
        if (replace) {
            prefs.asMap().keys.filter { !deviceOnly(it.name) }.forEach { prefs.removeAny(it) }
        }
        val present = prefs.asMap().keys.map { it.name }.toSet()
        values.forEach { (name, value) ->
            if (deviceOnly(name)) return@forEach
            if (!replace && name in present) return@forEach
            prefs.put(name, value)
        }
    }
}

@Suppress("UNCHECKED_CAST")
private fun MutablePreferences.removeAny(key: Preferences.Key<*>) {
    remove(key as Preferences.Key<Any>)
}

private fun MutablePreferences.put(name: String, value: PrefValue) {
    when (value) {
        is PrefValue.Bool -> this[booleanPreferencesKey(name)] = value.value
        is PrefValue.IntValue -> this[intPreferencesKey(name)] = value.value
        is PrefValue.LongValue -> this[longPreferencesKey(name)] = value.value
        is PrefValue.FloatValue -> this[floatPreferencesKey(name)] = value.value
        is PrefValue.DoubleValue -> this[doublePreferencesKey(name)] = value.value
        is PrefValue.Text -> this[stringPreferencesKey(name)] = value.value
        is PrefValue.TextSet -> this[stringSetPreferencesKey(name)] = value.value
    }
}

@Suppress("UNCHECKED_CAST")
private fun prefValueOf(value: Any?): PrefValue? = when (value) {
    is Boolean -> PrefValue.Bool(value)
    is Int -> PrefValue.IntValue(value)
    is Long -> PrefValue.LongValue(value)
    is Float -> PrefValue.FloatValue(value)
    is Double -> PrefValue.DoubleValue(value)
    is String -> PrefValue.Text(value)
    is Set<*> -> PrefValue.TextSet((value as Set<Any?>).filterIsInstance<String>().toSet())
    // Byte arrays and anything newer: nothing the app keeps today.
    else -> null
}
