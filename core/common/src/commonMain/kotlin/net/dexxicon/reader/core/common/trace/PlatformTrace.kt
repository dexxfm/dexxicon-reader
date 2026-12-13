package net.dexxicon.reader.core.common.trace

/**
 * issue #707 — named stretches in the platform's own performance trace: Perfetto on Android,
 * Instruments on iOS. While nothing records a trace these do next to nothing, so they stay in
 * release builds, which is what the pre-release performance check measures.
 */
expect object PlatformTrace {
    /** Starts stretch [name]; [cookie] tells apart two with the same name. Any thread may end it. */
    fun begin(name: String, cookie: Int)
    fun end(name: String, cookie: Int)
}
