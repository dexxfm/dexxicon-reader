package net.dexxicon.reader.di

import net.dexxicon.reader.core.data.ReadAlongRepository
import net.dexxicon.reader.core.common.di.ApplicationScope
import net.dexxicon.reader.core.common.profile.profileFilesDir
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource
import net.dexxicon.reader.core.data.webdav.WebDavDetailsStore
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.network.ConnectivityMonitor
import net.dexxicon.reader.core.serverapi.webdav.WebDavClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

import net.dexxicon.reader.core.data.pairing.NarrationAudiobooks
import net.dexxicon.reader.core.data.pairing.EmbeddedNarration
import net.dexxicon.reader.core.data.download.DownloadRepository
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.data.catalog.AudiobookshelfCatalogSource
import net.dexxicon.reader.core.data.catalog.KavitaCatalogSource
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.data.catalog.KomgaCatalogSource
import net.dexxicon.reader.core.data.catalog.CalibreCatalogSource
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource
import net.dexxicon.reader.core.data.catalog.CodexCatalogSource
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.data.catalog.StorytellerCatalogSource
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import net.dexxicon.reader.core.common.DexxiconDispatcher
import net.dexxicon.reader.core.common.Dispatcher
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.catalog.BookOrbitCatalogSource
import net.dexxicon.reader.core.data.catalog.GrimmoryCatalogSource
import net.dexxicon.reader.core.data.catalog.OpdsCatalogSource
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import javax.inject.Singleton

/**
 * Lives in `:app` (rather than `:core:data`) — same reason as every other Phase 1/2 module:
 * the Hilt Gradle plugin refuses to apply to a KMP module, and these classes (issue #76)
 * dropped `@Inject`/`@Singleton` when they moved to commonMain (`javax.inject` doesn't exist
 * on iOS), so they need explicit `@Provides` here instead of constructor injection —
 * `:shared`'s `AppContainer` builds the identical graph by hand for the same reason.
 */
@Module
@InstallIn(SingletonComponent::class)
object CatalogModule {

    @Provides
    @Singleton
    fun provideBookOrbitCatalogSource(
        api: BookOrbitBrowseApi,
        // issue #755 — Lazy: only reached once a merged book turns up, long after startup.
        progress: dagger.Lazy<net.dexxicon.reader.core.data.ReadingProgressRepository>,
    ): BookOrbitCatalogSource =
        BookOrbitCatalogSource(api) { serverId, bookIds -> progress.get().moveAudiobooksToHalves(serverId, bookIds) }

    @Provides
    @Singleton
    fun provideGrimmoryCatalogSource(api: GrimmoryBrowseApi): GrimmoryCatalogSource =
        GrimmoryCatalogSource(api)

    /** issue #327 */
    @Provides
    @Singleton
    fun provideKomgaCatalogSource(api: KomgaBrowseApi): KomgaCatalogSource = KomgaCatalogSource(api)

    /** issue #328 */
    @Provides
    @Singleton
    fun provideKavitaCatalogSource(api: KavitaBrowseApi): KavitaCatalogSource = KavitaCatalogSource(api)

    /** issue #352 */
    @Provides
    @Singleton
    fun provideAudiobookshelfCatalogSource(
        api: AudiobookshelfBrowseApi,
        // issue #873 — Lazy, as for BookOrbit: the progress repository's seeder needs this source.
        progress: dagger.Lazy<net.dexxicon.reader.core.data.ReadingProgressRepository>,
    ): AudiobookshelfCatalogSource =
        AudiobookshelfCatalogSource(api) { serverId, bookIds -> progress.get().moveAudiobooksToHalves(serverId, bookIds) }

    /** issue #329 */
    @Provides
    @Singleton
    fun provideCalibreCatalogSource(api: CalibreBrowseApi): CalibreCatalogSource = CalibreCatalogSource(api)

    /** issue #353 */
    @Provides
    @Singleton
    fun provideStumpCatalogSource(api: StumpApi): StumpCatalogSource = StumpCatalogSource(api)

    /** issue #511 */
    @Provides
    @Singleton
    fun provideCodexCatalogSource(api: CodexApi): CodexCatalogSource = CodexCatalogSource(api)

    /** issue #354 — one instance: browsing and Continue reading share its book list. */
    @Provides
    @Singleton
    fun provideStorytellerCatalogSource(api: StorytellerApi): StorytellerCatalogSource = StorytellerCatalogSource(api)

    @Provides
    @Singleton
    fun provideOpdsCatalogSource(client: OpdsClient): OpdsCatalogSource = OpdsCatalogSource(client)

    /** issue #616 — the same details folder as the shared container's, so each book is read once. */
    @Provides
    @Singleton
    fun provideWebDavCatalogSource(
        client: WebDavClient,
        connectivity: ConnectivityMonitor,
        preferences: AppPreferencesStore,
        @ApplicationScope scope: CoroutineScope,
        @ApplicationContext context: Context,
    ): WebDavCatalogSource = WebDavCatalogSource(
        client = client,
        detailsStore = WebDavDetailsStore(context.profileFilesDir().resolve("webdav").absolutePath),
        networkStatus = connectivity::currentStatus,
        readOnMobileData = { preferences.preferences.first().bookDetailsOnMobileData },
        background = scope,
    )

    @Provides
    @Singleton
    fun provideCatalogRepository(
        serverRepository: ServerRepository,
        grimmorySource: GrimmoryCatalogSource,
        bookOrbitSource: BookOrbitCatalogSource,
        komgaSource: KomgaCatalogSource,
        kavitaSource: KavitaCatalogSource,
        audiobookshelfSource: AudiobookshelfCatalogSource,
        opdsSource: OpdsCatalogSource,
        @Dispatcher(DexxiconDispatcher.IO) io: CoroutineDispatcher,
        calibreSource: CalibreCatalogSource,
        stumpSource: StumpCatalogSource,
        codexSource: CodexCatalogSource,
        storytellerSource: StorytellerCatalogSource,
        readAlongRepository: ReadAlongRepository,
        downloadRepository: DownloadRepository,
        @ApplicationContext context: Context,
        webDavSource: WebDavCatalogSource,
    ): CatalogRepository =
        CatalogRepository(
            serverRepository, grimmorySource, bookOrbitSource, komgaSource, kavitaSource,
            audiobookshelfSource, opdsSource, io, calibreSource, stumpSource, codexSource,
            storytellerSource,
            NarrationAudiobooks(
                readAlongRepository,
                EmbeddedNarration(downloadRepository, narrationDirectory(context), io),
            ),
            webDavSource,
        )
}

/** issue #617 — where narration inside a book's EPUB is copied out to play on its own. */
fun narrationDirectory(context: Context): String = context.cacheDir.resolve("narration").absolutePath
