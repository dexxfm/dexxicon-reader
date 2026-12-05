package net.dexxicon.reader.shared.di

import net.dexxicon.reader.core.data.sync.sessions.SessionSource

/** issue #534 — the platform reading sessions are reported from (BookOrbit's `source`). */
internal expect val platformSessionSource: SessionSource
