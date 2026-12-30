package net.dexxicon.reader.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileFilesDir
import java.io.File

/** Same db file, path, and name as the pre-KMP setup — an existing install's database opens
 * unchanged; only the migrations below it have moved (issue #58). A profile other than the
 * first has its own, in its folder (issue #937). */
fun getDatabaseBuilder(
    context: Context,
    profile: String = ProfileSpace.active,
): RoomDatabase.Builder<DexxiconDatabase> {
    val dbFile = databaseFile(context, profile)
    return Room.databaseBuilder<DexxiconDatabase>(context.applicationContext, dbFile.absolutePath)
}

/** issue #937 — [profile]'s database file, whether or not it's there yet. */
fun databaseFile(context: Context, profile: String): File =
    if (profile == ProfileSpace.FIRST) {
        context.applicationContext.getDatabasePath(DexxiconDatabase.NAME)
    } else {
        context.applicationContext.profileFilesDir(profile).resolve(DexxiconDatabase.NAME)
    }
