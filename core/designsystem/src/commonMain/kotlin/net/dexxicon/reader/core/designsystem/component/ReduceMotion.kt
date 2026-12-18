package net.dexxicon.reader.core.designsystem.component

import androidx.compose.runtime.Composable

/**
 * issue #805 — whether the system asks apps to cut down on motion: Android's "Remove animations"
 * (or an animator duration scale of 0), iOS's Reduce Motion. A curl page turn slides instead.
 * Follows the setting while the screen is showing.
 */
@Composable
expect fun rememberReduceMotion(): Boolean
