package net.dexxicon.reader.core.common

import platform.Foundation.NSString
import platform.Foundation.localizedCaseInsensitiveCompare

@Suppress("CAST_NEVER_SUCCEEDS") // A Kotlin String is an NSString here.
actual fun alphabeticalOrder(): Comparator<String> =
    Comparator { a, b -> (a as NSString).localizedCaseInsensitiveCompare(b).toInt() }
