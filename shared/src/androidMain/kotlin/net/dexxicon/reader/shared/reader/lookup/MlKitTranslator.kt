package net.dexxicon.reader.shared.reader.lookup

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.TranslateResult
import net.dexxicon.reader.core.data.lookup.Translator
import net.dexxicon.reader.core.data.lookup.TranslatorName
import net.dexxicon.reader.core.network.NetworkStatus

/**
 * issue #619 — translation by Google's ML Kit, on the phone. Each language is a model of about
 * 30 MB, downloaded once; English is built in, and everything goes by way of it.
 *
 * ML Kit starts itself with the app unless told not to; the app's manifest does, and this starts
 * it the first time it's needed instead.
 */
class MlKitTranslator(context: Context, private val networkStatus: () -> NetworkStatus) : Translator {
    private val models by lazy {
        MlKit.initialize(context)
        RemoteModelManager.getInstance()
    }

    override val name = TranslatorName.GOOGLE

    override suspend fun languages(): List<String> = TranslateLanguage.getAllLanguages()

    override suspend fun translate(text: String, from: String, to: String, download: Boolean): TranslateResult {
        listOf(from, to).firstOrNull { TranslateLanguage.fromLanguageTag(it) == null }?.let { return TranslateResult.Unsupported(it) }
        val missing = try {
            listOf(from, to) - onPhone()
        } catch (e: Exception) {
            return failed(e)
        }
        if (missing.isNotEmpty()) {
            if (!download) return TranslateResult.NeedsDownload(missing)
            missing.forEach { language -> download(language)?.let { return TranslateResult.Failed(it) } }
        }
        val client = try {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
        } catch (e: Exception) {
            return failed(e)
        }
        return try {
            TranslateResult.Done(client.translate(text).result())
        } catch (e: Exception) {
            failed(e)
        } finally {
            client.close()
        }
    }

    /**
     * issue #774 — any error from ML Kit says translation isn't available; none closes the app.
     * A cancelled look-up is passed on, as coroutines expect.
     */
    private fun failed(e: Exception): TranslateResult.Failed {
        if (e is CancellationException) throw e
        val detail = if (e is MlKitException) "code ${e.errorCode}" else e::class.simpleName
        Logger.w("Translate", "ML Kit failed: $detail")
        return TranslateResult.Failed(LookUpFailure.UNAVAILABLE)
    }

    /** With English, which needs no download. */
    private suspend fun onPhone(): Set<String> =
        models.getDownloadedModels(TranslateRemoteModel::class.java).result().mapTo(mutableSetOf(TranslateLanguage.ENGLISH)) { it.language }

    /** Without English: it's part of the app, and can't be removed. */
    override suspend fun downloaded(): List<String> = try {
        (onPhone() - TranslateLanguage.ENGLISH).toList()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        emptyList()
    }

    override suspend fun download(language: String): LookUpFailure? {
        // ML Kit would wait for a connection for as long as it takes.
        if (networkStatus() == NetworkStatus.UNAVAILABLE) return LookUpFailure.NO_CONNECTION
        return try {
            withTimeout(DOWNLOAD_LIMIT_MS) {
                models.download(model(language), DownloadConditions.Builder().build()).result()
            }
            null
        } catch (_: TimeoutCancellationException) {
            LookUpFailure.NO_CONNECTION
        } catch (e: Exception) {
            failed(e).failure
        }
    }

    override suspend fun remove(language: String) {
        try {
            models.deleteDownloadedModel(model(language)).result()
        } catch (e: Exception) {
            failed(e)
        }
    }

    private fun model(language: String) = TranslateRemoteModel.Builder(language).build()

    private companion object {
        const val DOWNLOAD_LIMIT_MS = 180_000L
    }
}

private suspend fun <T> Task<T>.result(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            !continuation.isActive -> Unit
            task.isCanceled -> continuation.cancel(CancellationException("The task was cancelled"))
            error != null -> continuation.resumeWithException(error)
            else -> continuation.resume(task.result)
        }
    }
}
