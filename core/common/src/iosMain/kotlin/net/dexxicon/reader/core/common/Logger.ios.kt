package net.dexxicon.reader.core.common

import platform.Foundation.NSLog

/**
 * `NSLog` writes to the unified log, which Settings › Report a problem reads back for its zip
 * (issue #874). The text is NSLog's format, so every `%` in it (a URL, a percentage) is doubled
 * to print as itself rather than be read as a format specifier with no argument behind it.
 * (Passing the text as an argument to "%@" doesn't work from Kotlin: a Kotlin String in a C
 * variadic call goes over as a C string, not an NSString, and NSLog crashes on it.)
 */
actual object Logger {
    actual fun i(tag: String, message: String) {
        NSLog(logText(tag, message))
    }

    actual fun w(tag: String, message: String) {
        NSLog(logText(tag, "WARN $message"))
    }
}

/** `[tag] message`, with `%` doubled for NSLog's format. */
internal fun logText(tag: String, message: String): String = "[$tag] $message".replace("%", "%%")
