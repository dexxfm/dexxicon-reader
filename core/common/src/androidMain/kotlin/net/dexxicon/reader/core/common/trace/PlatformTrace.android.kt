package net.dexxicon.reader.core.common.trace

import android.os.Trace

actual object PlatformTrace {
    actual fun begin(name: String, cookie: Int) = Trace.beginAsyncSection(name, cookie)
    actual fun end(name: String, cookie: Int) = Trace.endAsyncSection(name, cookie)
}
