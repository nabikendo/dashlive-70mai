package com.dashlive.app

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.TextureView
import org.robolectric.Robolectric
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.Collections
import kotlin.concurrent.thread

/** SPS e PPS de verdade da A200 (640×360). */
internal val CAMERA_SPS: ByteArray = Base64.getDecoder().decode("Z2QAM6wVFKCgL/lm4CAgKAAAH0AAB1MAIA==")
internal val CAMERA_PPS: ByteArray = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0xB0.toByte())

/** Vídeo ao vivo de mentira: um servidor RTSP que entrega H.264 por TCP, em pacotes RTP, como a A200. */
internal class FakeStream(private val sps: ByteArray = CAMERA_SPS, private val pps: ByteArray = CAMERA_PPS) : AutoCloseable {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val url = "rtsp://127.0.0.1:${server.localPort}/livestream/12"
    @Volatile private var client: Socket? = null
    val playing get() = client != null
    /** Tudo o que foi mandado: os pedaços (NAL) de cada quadro. */
    val sent = ArrayList<List<ByteArray>>()
    private var seq = 0
    private var rtp = 0xFFFF_0000L

    init {
        thread(isDaemon = true) { while (!server.isClosed) runCatching { serve(server.accept()) } }
    }

    private fun serve(s: Socket) {
        val input = s.getInputStream().bufferedReader()
        while (true) {
            val request = input.readLine() ?: return
            val head = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            val b64 = Base64.getEncoder()
            val body = if (!request.startsWith("DESCRIBE")) "" else
                "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=fmtp:96 packetization-mode=1;sprop-parameter-sets=" +
                    "${b64.encodeToString(sps)},${b64.encodeToString(pps)}\r\na=control:track1\r\n"
            s.getOutputStream().write(("RTSP/1.0 200 OK\r\n${head.first { it.startsWith("CSeq") }}\r\nSession: 7\r\nContent-Length: ${body.length}\r\n\r\n$body").toByteArray())
            if (request.startsWith("PLAY")) { rtp = (rtp * 31) and 0xFFFFFFFFL; client = s }
        }
    }

    /** Manda um quadro feito de [nals]; os grandes vão divididos, os pequenos do começo vão juntos ([together]). */
    fun frame(vararg nals: ByteArray, together: Int = 0) {
        rtp = (rtp + 3000) and 0xFFFFFFFFL
        sent += nals.toList()
        val out = client!!.getOutputStream()
        if (together > 0) packet(out, byteArrayOf(24) + nals.take(together).map { byteArrayOf((it.size shr 8).toByte(), it.size.toByte()) + it }.reduce(ByteArray::plus), false)
        for ((i, n) in nals.withIndex().drop(together)) {
            val last = i == nals.lastIndex
            if (n.size <= MTU) { packet(out, n, last); continue }
            val parts = n.drop(1).chunked(MTU)
            for ((k, p) in parts.withIndex()) {
                val flag = if (k == 0) 0x80 else if (k == parts.lastIndex) 0x40 else 0
                packet(out, byteArrayOf(((n[0].toInt() and 0xE0) or 28).toByte(), (flag or (n[0].toInt() and 0x1F)).toByte()) + p, last && k == parts.lastIndex)
            }
        }
        out.flush()
    }

    /** Um segundo de vídeo: um quadro-chave e 29 comuns. */
    fun second() = repeat(30) { i ->
        val id = sent.size
        if (i == 0) frame(sps, pps, slice(0x65, 4000, id), together = 2) else frame(slice(0x41, 600, id), slice(0x41, 300, id))
    }

    private fun packet(out: OutputStream, payload: ByteArray, marker: Boolean) {
        val b = ByteArrayOutputStream()
        val len = payload.size + 12
        for (x in intArrayOf(0x24, 0, len shr 8, len, 0x80, (if (marker) 0x80 else 0) or 96, seq shr 8, seq)) b.write(x)
        for (k in 3 downTo 0) b.write((rtp shr (8 * k)).toInt())
        repeat(4) { b.write(1) }
        b.write(payload)
        seq++
        out.write(b.toByteArray())
    }

    fun drop() { client?.close(); client = null }

    override fun close() { drop(); server.close() }

    companion object {
        private const val MTU = 1400
        /** Um pedaço de imagem de mentira, diferente a cada [id]. */
        fun slice(type: Int, size: Int, id: Int) = ByteArray(size) { ((it * 7 + id) % 200 + 20).toByte() }.also { it[0] = type.toByte() }
    }
}

/** Galeria de mentira: guarda o que o app entrega ao Android. */
internal class FakeGallery : ContentProvider() {
    class Item(val values: ContentValues, val file: File) {
        val name: String get() = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        val ready get() = values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0
    }

    val items: MutableMap<Long, Item> = Collections.synchronizedMap(LinkedHashMap())
    /** Os que já aparecem para a pessoa. */
    val ready get() = synchronized(items) { items.values.filter { it.ready } }
    var full = false

    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val id = items.size + 1L
        items[id] = Item(ContentValues(values), File.createTempFile("galeria", null).apply { deleteOnExit() })
        return ContentUris.withAppendedId(uri, id)
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (full) throw java.io.FileNotFoundException("sem espaço")
        return ParcelFileDescriptor.open(items[ContentUris.parseId(uri)]!!.file, ParcelFileDescriptor.parseMode(mode))
    }
    override fun update(uri: Uri, v: ContentValues?, w: String?, a: Array<String>?): Int { items[ContentUris.parseId(uri)]!!.values.putAll(v); return 1 }
    override fun delete(uri: Uri, w: String?, a: Array<String>?): Int { items.remove(ContentUris.parseId(uri)); return 1 }
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri) = null

    companion object {
        fun install(): FakeGallery = Robolectric.buildContentProvider(FakeGallery::class.java).create(MediaStore.AUTHORITY).get()
    }
}

/** Liga a tela do app a um vídeo: no teste o [TextureView] não ganha superfície sozinho. */
internal fun MainScreen.attachVideo(stream: FakeStream) {
    activity.findViewById<TextureView>(R.id.textureView).setSurfaceTexture(SurfaceTexture(0))
    activity.video.start()
    check(until { stream.playing }) { "o app não abriu o vídeo" }
}

/** Passa [seconds] s com vídeo chegando; espera o app receber cada segundo. */
internal fun MainScreen.watch(stream: FakeStream, seconds: Int) = repeat(seconds) {
    stream.second()
    val last = stream.sent.last().last()
    check(until { activity.video.recent.last(1_000, android.os.SystemClock.elapsedRealtime())?.frames?.last()?.bytes?.let { it.size >= last.size && it.copyOfRange(it.size - last.size, it.size).contentEquals(last) } == true }) { "o vídeo não chegou" }
    advance(1_000)
}
