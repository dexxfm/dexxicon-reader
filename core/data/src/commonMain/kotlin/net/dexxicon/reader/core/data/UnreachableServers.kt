package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.model.Server

/**
 * issue #341 — why a list that every server failed to give is empty. A server that couldn't be
 * reached is named ("Couldn't reach Home Orbit") rather than shown as the system's own error
 * text, which on iOS is a whole NSURLErrorDomain dump. Any other failure (a sign-in that
 * expired, a server error) is told as it is.
 */
internal fun combinedFailure(results: List<Pair<Server?, Outcome<*>>>): Outcome.Failure {
    val failures = results.mapNotNull { (server, outcome) -> (outcome as? Outcome.Failure)?.let { server to it.error } }
    val first = failures.firstOrNull()?.second
        ?: return Outcome.Failure(DexxiconError.Network(unreachableMessage(emptyList())))
    if (!first.isUnreachable) return Outcome.Failure(first)
    val names = failures.filter { it.second.isUnreachable }.mapNotNull { it.first?.displayName }.distinct()
    return Outcome.Failure(DexxiconError.Network(unreachableMessage(names)))
}

/** "Couldn't reach Home Orbit", for one or two servers by name, else all of them. */
internal fun unreachableMessage(names: List<String>): String = when (names.size) {
    0 -> "Couldn't reach your server"
    1 -> "Couldn't reach ${names[0]}"
    2 -> "Couldn't reach ${names[0]} or ${names[1]}"
    else -> "Couldn't reach your servers"
}
