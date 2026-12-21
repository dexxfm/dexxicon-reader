package net.dexxicon.reader.core.common

import platform.Foundation.NSLog

/**
 * `NSLog` writes to the unified log, which Settings › Report a problem reads back for its zip
 * (issue #874). The text goes in as an argument, never as the format, so a `%` in a message
 * (a URL, a percentage) can't be read as a format specifier.
 */
actual object Logger {
    actual fun i(tag: String, message: String) {
        NSLog("%@", "[$tag] $message")
    }

    actual fun w(tag: String, message: String) {
        NSLog("%@", "[$tag] WARN $message")
    }
}
