package net.dexxicon.reader.di

import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import net.dexxicon.reader.core.serverapi.annotation.AnnotationApi
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.kosync.KoSyncApi
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi
import net.dexxicon.reader.core.serverapi.user.NativeUserApi
import javax.inject.Singleton

/**
 * Lives in `:app` (rather than `:core:serverapi`) because Hilt modules are only compiled
 * where the components are, and `:core:serverapi` is now a Kotlin Multiplatform module — see
 * `NetworkModule`'s own doc comment for the full reasoning (same one applies here).
 *
 * Every `:core:serverapi` API is Ktor-backed now (issues #52, #56), sharing the one
 * [HttpClient] [ServerAuthModule] builds — these classes can't carry `@Inject` in commonMain
 * (`javax.inject` isn't available on iOS), so, like [ServerAuthModule], this module supplies
 * them explicitly instead of relying on constructor injection.
 */
@Module
@InstallIn(SingletonComponent::class)
object ServerApiModule {

    @Provides
    @Singleton
    fun provideGrimmoryBrowseApi(client: HttpClient): GrimmoryBrowseApi = GrimmoryBrowseApi(client)

    /** issue #327 */
    @Provides
    @Singleton
    fun provideKomgaBrowseApi(client: HttpClient): KomgaBrowseApi = KomgaBrowseApi(client)

    /** issue #329 */
    @Provides
    @Singleton
    fun provideCalibreBrowseApi(client: HttpClient): CalibreBrowseApi = CalibreBrowseApi(client)

    /** issue #353 */
    @Provides
    @Singleton
    fun provideStumpApi(client: HttpClient): StumpApi = StumpApi(client)

    /** issue #616 */
    @Provides
    @Singleton
    fun provideWebDavClient(client: HttpClient): net.dexxicon.reader.core.serverapi.webdav.WebDavClient =
        net.dexxicon.reader.core.serverapi.webdav.WebDavClient(client)

    /** issue #616 */
    @Provides
    @Singleton
    fun provideWebDavProgressStore(
        client: net.dexxicon.reader.core.serverapi.webdav.WebDavClient,
    ): net.dexxicon.reader.core.data.webdav.WebDavProgressStore = net.dexxicon.reader.core.data.webdav.WebDavProgressStore(client)


    /** issue #511 */
    @Provides
    @Singleton
    fun provideCodexApi(client: HttpClient): CodexApi = CodexApi(client)

    /** issue #354 */
    @Provides
    @Singleton
    fun provideStorytellerApi(client: HttpClient): StorytellerApi = StorytellerApi(client)

    /** issue #328 */
    @Provides
    @Singleton
    fun provideKavitaBrowseApi(client: HttpClient): KavitaBrowseApi = KavitaBrowseApi(client)

    /** issue #352 */
    @Provides
    @Singleton
    fun provideAudiobookshelfBrowseApi(client: HttpClient): AudiobookshelfBrowseApi = AudiobookshelfBrowseApi(client)

    @Provides
    @Singleton
    fun provideBookOrbitBrowseApi(client: HttpClient): BookOrbitBrowseApi = BookOrbitBrowseApi(client)

    /** issue #291 — OPDS 2.0 / 1.2 catalogs (Gutenberg, Open Library, custom). */
    @Provides
    @Singleton
    fun provideOpdsClient(client: HttpClient): OpdsClient = OpdsClient(client)

    @Provides
    @Singleton
    fun provideKoSyncApi(client: HttpClient): KoSyncApi = KoSyncApi(client)

    @Provides
    @Singleton
    fun provideAnnotationApi(client: HttpClient): AnnotationApi = AnnotationApi(client)

    @Provides
    @Singleton
    fun provideBookmarkApi(client: HttpClient): BookmarkApi = BookmarkApi(client)

    @Provides
    @Singleton
    fun provideNativeProgressApi(client: HttpClient): NativeProgressApi = NativeProgressApi(client)

    @Provides
    @Singleton
    fun provideNativeUserApi(client: HttpClient): NativeUserApi = NativeUserApi(client)
}
