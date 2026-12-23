package net.dexxicon.reader.core.common

/**
 * issue #900 — text in alphabetical order as the phone's language has it, whatever the case: "Émile"
 * stands with the E's, not after "Zola", and Chinese, Russian and other scripts have an order of
 * their own. Comparing `lowercase()` text goes by character code instead, so use this for any list
 * a reader sees.
 */
expect fun alphabeticalOrder(): Comparator<String>

/** Things in the alphabetical order of their [text] ([alphabeticalOrder]). */
fun <T> alphabetically(text: (T) -> String): Comparator<T> = compareBy(alphabeticalOrder(), text)

/** The same, with things that have no [text] after all the others. */
fun <T> alphabeticallyNullsLast(text: (T) -> String?): Comparator<T> = compareBy(nullsLast(alphabeticalOrder()), text)
