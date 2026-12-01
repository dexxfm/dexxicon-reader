package net.dexxicon.reader.shared.settings

/** Whether this platform's audiobook player can skip silence (issue #425: iOS's can't). */
internal expect val platformSupportsSkipSilence: Boolean
