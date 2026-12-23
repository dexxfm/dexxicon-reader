package net.dexxicon.reader.shared.reader.readalong.ai

import android.icu.text.Transliterator

private val simplify: Transliterator? by lazy { runCatching { Transliterator.getInstance("Hant-Hans") }.getOrNull() }

internal actual fun simplifiedChinese(text: String): String = simplify?.transliterate(text) ?: text
