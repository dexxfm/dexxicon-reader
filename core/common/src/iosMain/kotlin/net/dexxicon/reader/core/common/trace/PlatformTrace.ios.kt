package net.dexxicon.reader.core.common.trace

/**
 * Signposts are a Swift macro-like API with no usable Kotlin/Native binding, so the app's Swift
 * side sets [sink] to `OSSignposter` at launch. Without one (unit tests) this does nothing.
 */
actual object PlatformTrace {
    /** Told (name, cookie, true) as a stretch starts and (name, cookie, false) as it ends. */
    var sink: ((name: String, cookie: Int, begins: Boolean) -> Unit)? = null

    actual fun begin(name: String, cookie: Int) {
        sink?.invoke(name, cookie, true)
    }

    actual fun end(name: String, cookie: Int) {
        sink?.invoke(name, cookie, false)
    }
}
