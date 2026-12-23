package net.dexxicon.reader.shared.catalog

import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.localizedStringForLocaleIdentifier

internal actual fun languageTagName(tag: String): String? = NSLocale.currentLocale.localizedStringForLocaleIdentifier(tag)
