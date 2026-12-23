package net.dexxicon.reader.shared.catalog

import java.util.Locale

internal actual fun languageTagName(tag: String): String? = Locale.forLanguageTag(tag).displayName
