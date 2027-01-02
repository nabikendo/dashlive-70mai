package com.dashlive.app

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import java.io.ByteArrayOutputStream
import java.io.File

/** Abre um MP4 com o leitor do ExoPlayer, como um player faria. */
@Suppress("DEPRECATION")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class Mp4Reader(file: File) : ExtractorOutput, TrackOutput {
    class Sample(val timeUs: Long, val key: Boolean, val bytes: ByteArray) {
        /** Os pedaços (NAL) do quadro. */
        val nals: List<ByteArray>
            get() {
                val starts = (0..bytes.size - 4).filter { bytes[it].toInt() == 0 && bytes[it + 1].toInt() == 0 && bytes[it + 2].toInt() == 0 && bytes[it + 3].toInt() == 1 }
                return starts.mapIndexed { i, s -> bytes.copyOfRange(s + 4, starts.getOrNull(i + 1) ?: bytes.size) }
            }
    }

    lateinit var format: Format
    val samples = ArrayList<Sample>()
    var durationUs = 0L
    private val data = ByteArrayOutputStream()

    init {
        val all = file.readBytes()
        var pos = 0
        val reader = DataReader { buf, off, len ->
            if (pos >= all.size) C.RESULT_END_OF_INPUT else minOf(len, all.size - pos).also { System.arraycopy(all, pos, buf, off, it); pos += it }
        }
        val mp4 = Mp4Extractor().apply { init(this@Mp4Reader) }
        var input = DefaultExtractorInput(reader, 0, all.size.toLong())
        val seek = PositionHolder()
        while (true) when (mp4.read(input, seek)) {
            Extractor.RESULT_END_OF_INPUT -> break
            Extractor.RESULT_SEEK -> { pos = seek.position.toInt(); input = DefaultExtractorInput(reader, seek.position, all.size.toLong()) }
        }
    }

    override fun track(id: Int, type: Int) = this
    override fun endTracks() {}
    override fun seekMap(seekMap: SeekMap) { durationUs = seekMap.durationUs }
    override fun format(format: Format) { this.format = format }
    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        val buf = ByteArray(length)
        return input.read(buf, 0, length).also { if (it > 0) data.write(buf, 0, it) }
    }
    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        this.data.write(data.data, data.position, length)
        data.skipBytes(length)
    }
    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        val all = data.toByteArray()
        samples += Sample(timeUs, flags and C.BUFFER_FLAG_KEY_FRAME != 0, all.copyOfRange(all.size - offset - size, all.size - offset))
        data.reset()
    }
}
