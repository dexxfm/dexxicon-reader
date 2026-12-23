package net.dexxicon.reader.core.common

import java.text.Collator
import java.util.Locale

actual fun alphabeticalOrder(): Comparator<String> {
    val collator = Collator.getInstance(Locale.getDefault()).apply {
        strength = Collator.TERTIARY
        // "é" written as one character or as "e" and an accent is the same letter.
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }
    return Comparator { a, b -> collator.compare(a, b) }
}
