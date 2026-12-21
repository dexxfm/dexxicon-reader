package net.dexxicon.reader.core.media

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser

/**
 * issue #872 — Media3's default readers, with its MP4 reader wrapped in [LongAudioMp4Extractor],
 * so a very long single-file audiobook plays instead of running out of memory. Everything else
 * (MP3, Ogg, FLAC, and ordinary-length MP4 files) is read exactly as before.
 */
@OptIn(UnstableApi::class)
class AudiobookExtractorsFactory(
    private val base: DefaultExtractorsFactory = DefaultExtractorsFactory(),
) : ExtractorsFactory {

    override fun createExtractors(): Array<Extractor> = wrap(base.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(base.createExtractors(uri, responseHeaders))

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory =
        apply { base.setSubtitleParserFactory(subtitleParserFactory) }

    @Deprecated("As ExtractorsFactory's own")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory =
        apply {
            @Suppress("DEPRECATION")
            base.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): ExtractorsFactory =
        apply { base.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies) }

    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory =
        apply { base.setParseHagcMetadata(parseHagcMetadata) }

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> = Array(extractors.size) { i ->
        val extractor = extractors[i]
        if (extractor.underlyingImplementation is Mp4Extractor) LongAudioMp4Extractor(extractor) else extractor
    }
}
