package com.dashlive.app

import android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
import android.media.MediaCodec.BufferInfo
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.Mp4Muxer
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer

/** Grava um trecho do [RecentVideo] em MP4, com os quadros exatamente como vieram da câmera. */
internal object ClipFile {
    private val START = byteArrayOf(0, 0, 0, 1)

    @OptIn(UnstableApi::class)
    fun write(clip: RecentVideo.Clip, out: FileOutputStream) {
        val (w, h) = H264Sps.size(clip.sps) ?: (640 to 360)
        val muxer = Mp4Muxer.Builder(out)
            .setLastFrameDurationBehavior(Mp4Muxer.LAST_FRAME_DURATION_BEHAVIOR_DUPLICATE_PREV_DURATION).build()
        val track = muxer.addTrack(
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(w).setHeight(h)
                .setInitializationData(listOf(START + clip.sps, START + clip.pps)).build()
        )
        val info = BufferInfo()
        for (f in clip.frames) {
            val data = if (f.key) withoutHeaders(f.bytes) else f.bytes
            info.set(0, data.size, f.timeUs, if (f.key) BUFFER_FLAG_KEY_FRAME else 0)
            muxer.writeSampleData(track, ByteBuffer.wrap(data), info)
        }
        muxer.close()
    }

    /** No MP4, SPS e PPS ficam só no cabeçalho do arquivo, não repetidos em cada quadro-chave. */
    private fun withoutHeaders(frame: ByteArray): ByteArray {
        val starts = (0..frame.size - 5).filter { i -> START.indices.all { frame[i + it] == START[it] } }
        val out = ByteArrayOutputStream(frame.size)
        for ((i, s) in starts.withIndex()) {
            if (frame[s + 4].toInt() and 0x1F in 7..8) continue
            out.write(frame, s, (starts.getOrNull(i + 1) ?: frame.size) - s)
        }
        return out.toByteArray()
    }
}
