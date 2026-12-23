package net.dexxicon.reader.core.common.ebook

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.CFStringConvertIANACharSetNameToEncoding
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFStringEncodingInvalidId
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create

// NSString answers nil for bytes the encoding doesn't have.
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun decodeCharset(bytes: ByteArray, charset: String): String? {
    if (bytes.isEmpty()) return ""
    val name = CFBridgingRetain(wideCharset(charset))
    val encoding = try {
        @Suppress("UNCHECKED_CAST")
        CFStringConvertIANACharSetNameToEncoding(name as CFStringRef?)
    } finally {
        name?.let(::CFRelease)
    }
    if (encoding == kCFStringEncodingInvalidId) return null
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    return NSString.create(data = data, encoding = CFStringConvertEncodingToNSStringEncoding(encoding)) as String?
}
