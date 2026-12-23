package net.dexxicon.reader.shared.reader.readalong.ai

import platform.Foundation.NSString
import platform.Foundation.stringByApplyingTransform

@Suppress("CAST_NEVER_SUCCEEDS") // A Kotlin String is an NSString here.
internal actual fun simplifiedChinese(text: String): String =
    (text as NSString).stringByApplyingTransform("Hant-Hans", reverse = false) ?: text
