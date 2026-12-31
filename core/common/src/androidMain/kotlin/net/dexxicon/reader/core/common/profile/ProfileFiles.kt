package net.dexxicon.reader.core.common.profile

import android.content.Context
import java.io.File

/** issue #937 — [id]'s files: the app's own files folder for the first profile. */
fun Context.profileFilesDir(id: String = ProfileSpace.active): File =
    if (id == ProfileSpace.FIRST) filesDir else filesDir.resolve(ProfileSpace.folder(id)).apply { mkdirs() }

/**
 * issue #937 — where [id]'s sign-ins are kept, for a profile other than the first: outside
 * Android's backup of the app, like the first profile's (see `backup_rules.xml`).
 */
fun Context.profileNoBackupDir(id: String): File =
    noBackupFilesDir.resolve(ProfileSpace.folder(id)).apply { mkdirs() }
