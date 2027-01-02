package com.dashlive.app

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Guarda o momento: foto e os últimos 30 s do vídeo, a pedido ou sozinho num "FREIE!". Vai para o álbum "DashLive" da
 * galeria (antes do Android 10, para a pasta do app). É a imagem ao vivo, menor que a gravação do cartão da câmera.
 */
internal class Captures(
    private val a: Activity,
    private val video: LiveVideo,
    private val handler: Handler,
    private val toast: (String) -> Unit,
) {
    private val disk = Executors.newSingleThreadExecutor()
    private var brakeAt = Long.MIN_VALUE / 2
    private var pending = false
    private val saveBrake = Runnable {
        pending = false
        save(video.recent.last(CLIP_MS, SystemClock.elapsedRealtime()), "FREIE_") { "Vídeo do aviso de colisão salvo na galeria" }
    }

    fun photo() {
        val image = video.photo() ?: return toast("Ainda não há imagem da câmera para fotografar.")
        store("", "jpg", "image/jpeg", "Foto salva na galeria") { image.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    fun clip() {
        val clip = video.recent.last(CLIP_MS, SystemClock.elapsedRealtime())
        if (clip == null) toast("Ainda não há vídeo da câmera para salvar.")
        else save(clip, "") { "Últimos ${clip.seconds} s salvos na galeria" }
    }

    /** O app mandou frear: espera um pouco, para pegar também o que acontece depois, e salva uma vez só. */
    fun onBrake() {
        val now = SystemClock.elapsedRealtime()
        if (pending || now - brakeAt < CLIP_MS) return
        brakeAt = now
        pending = true
        handler.postDelayed(saveBrake, AFTER_MS)
    }

    /** O app vai sair da frente (e o vídeo, parar): não espera mais para salvar. */
    fun onStop() {
        handler.removeCallbacks(saveBrake)
        if (pending) saveBrake.run()
    }

    fun close() = disk.shutdown() // o que já começou termina

    private fun save(clip: RecentVideo.Clip?, tag: String, done: () -> String) {
        if (clip != null) store(tag, "mp4", "video/mp4", done()) { ClipFile.write(clip, it) }
    }

    private fun store(tag: String, ext: String, mime: String, done: String, write: (FileOutputStream) -> Unit) {
        val name = "DashLive_$tag${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.$ext"
        disk.execute {
            val msg = runCatching {
                if (Build.VERSION.SDK_INT >= 29) { toGallery(name, mime, write); done } else {
                    val file = File(a.getExternalFilesDir(Environment.DIRECTORY_DCIM), name)
                    FileOutputStream(file).use(write)
                    "Salvo em ${file.path}"
                }
            }.getOrElse { "Não deu para salvar: ${it.message ?: it.javaClass.simpleName}" }
            a.runOnUiThread { toast(msg) }
        }
    }

    private fun toGallery(name: String, mime: String, write: (FileOutputStream) -> Unit) {
        val files = a.applicationContext.contentResolver
        val table = if (mime.startsWith("image")) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = files.insert(table, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/DashLive")
            put(MediaStore.MediaColumns.IS_PENDING, 1) // só aparece na galeria depois de pronto
        }) ?: throw IOException("a galeria não aceitou o arquivo")
        try {
            val fd = files.openFileDescriptor(uri, "rw") ?: throw IOException("a galeria não abriu o arquivo")
            ParcelFileDescriptor.AutoCloseOutputStream(fd).use(write)
            files.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            files.delete(uri, null, null) // nada de arquivo pela metade na galeria
            throw e
        }
    }

    private companion object {
        const val CLIP_MS = 30_000L
        /** Quanto do vídeo salvo num "FREIE!" é de depois do aviso. */
        const val AFTER_MS = 10_000L
    }
}
