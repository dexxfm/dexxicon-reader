package net.dexxicon.reader.core.database

import androidx.room.Room
import androidx.room.RoomDatabase
import net.dexxicon.reader.core.common.profile.profileDocumentsDirectory

/** iOS has no prior install to preserve — this is a fresh database in the app's Documents
 * directory, created by the same migration chain up to the current version (issue #58). A
 * profile other than the first has its own, in its folder there (issue #937). */
fun getDatabaseBuilder(): RoomDatabase.Builder<DexxiconDatabase> =
    Room.databaseBuilder<DexxiconDatabase>(name = profileDocumentsDirectory() + "/" + DexxiconDatabase.NAME)
