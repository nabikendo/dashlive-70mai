package com.dashlive.app

import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/** Foto e últimos 30 s: da câmera (de mentira) até o arquivo na galeria, passando pela tela e pelo player de verdade. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // JPEG de verdade
class CapturesTest {
    private val stream = FakeStream()
    private lateinit var gallery: FakeGallery
    private lateinit var s: MainScreen

    @Before fun open() {
        gallery = FakeGallery.install()
        s = MainScreen(prefs = mapOf("custom" to stream.url, "startRoad" to false)) // sem a Estrada desenhando, o teste é mais rápido
    }
    @After fun close() { s.close(); stream.close() }

    private fun tap(id: Int) { s.activity.findViewById<View>(id).performClick(); s.advance(50) }
    private fun toastIs(text: String) = assertTrue("${ShadowToast.getTextOfLatestToast()}", s.until { ShadowToast.getTextOfLatestToast() == text })

    @Test fun salvaOsUltimos30Segundos() {
        s.attachVideo(stream)
        s.watch(stream, 36)
        tap(R.id.btnClip)
        assertTrue(s.until { gallery.ready.size == 1 })
        val item = gallery.ready[0]
        assertTrue(item.name, Regex("DashLive_\\d{8}_\\d{6}\\.mp4").matches(item.name))
        assertEquals("DCIM/DashLive", item.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        val mp4 = Mp4Reader(item.file)
        assertEquals(640, mp4.format.width); assertEquals(360, mp4.format.height)
        assertTrue("${mp4.durationUs}", mp4.durationUs in 28_500_000..31_100_000) // a câmera de mentira anda um pouco mais devagar que o relógio
        // os quadros são os últimos que a câmera mandou, sem faltar pedaço nenhum
        val sent = stream.sent.takeLast(mp4.samples.size)
        for ((got, want) in mp4.samples.zip(sent)) {
            val image = want.filter { it[0].toInt() and 0x1F !in 7..8 }
            assertEquals(image.size, got.nals.size)
            for ((a, b) in got.nals.zip(image)) assertArrayEquals(b, a)
            assertEquals(want.size == 3, got.key)
        }
        assertTrue(mp4.samples[0].key)
        toastIs("Últimos ${(mp4.durationUs / 1e6 + 0.45).toInt()} s salvos na galeria")
    }

    @Test fun aQuedaDaCameraNaoPerdeOQueJaChegou() {
        s.attachVideo(stream)
        s.watch(stream, 12)
        stream.drop() // a câmera desligou
        s.advance(2_000)
        tap(R.id.btnClip)
        assertTrue(s.until { gallery.ready.size == 1 })
        assertEquals(360, Mp4Reader(gallery.ready[0].file).samples.size)
        // voltou: o próximo trecho junta os dois lados da queda, com o tempo parado no meio
        assertTrue(s.until { stream.playing })
        s.watch(stream, 5)
        tap(R.id.btnClip)
        assertTrue(s.until { gallery.ready.size == 2 })
        val mp4 = Mp4Reader(gallery.ready[1].file)
        assertEquals(510, mp4.samples.size)
        assertTrue("${mp4.durationUs}", mp4.durationUs > 19_000_000)
    }

    @Test fun foto() {
        s.attachVideo(stream)
        s.watch(stream, 1)
        assertTrue(s.until { s.activity.video.live })
        tap(R.id.btnPhoto)
        assertTrue(s.until { gallery.ready.size == 1 })
        assertTrue(gallery.ready[0].name.endsWith(".jpg"))
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(gallery.ready[0].file.path, o)
        assertEquals("image/jpeg", o.outMimeType)
        assertEquals(640 to 360, o.outWidth to o.outHeight)
        toastIs("Foto salva na galeria")
    }

    @Test fun freieSalvaUmaVezComOQueVemDepois() {
        s.attachVideo(stream)
        s.watch(stream, 25)
        repeat(20) { s.activity.captures.onBrake() } // um por quadro analisado
        s.watch(stream, 9)
        assertEquals(0, gallery.items.size)
        s.watch(stream, 2)
        assertTrue(s.until { gallery.ready.size == 1 })
        assertTrue(gallery.ready[0].name, gallery.ready[0].name.startsWith("DashLive_FREIE_"))
        toastIs("Vídeo do aviso de colisão salvo na galeria")
        s.activity.captures.onBrake() // o mesmo susto ainda
        s.watch(stream, 12)
        assertEquals(1, gallery.items.size)
        s.watch(stream, 8)
        s.activity.captures.onBrake()
        s.watch(stream, 11)
        assertTrue(s.until { gallery.ready.size == 2 })
    }

    @Test fun sairDoAppSalvaNaHora() {
        s.attachVideo(stream)
        s.watch(stream, 5)
        s.activity.captures.onBrake()
        s.watch(stream, 1)
        s.leave()
        assertTrue(s.until { gallery.ready.size == 1 })
        assertEquals(180, Mp4Reader(gallery.ready[0].file).samples.size)
        s.comeBack()
    }

    @Test fun semVideoDizQueNaoHa() {
        tap(R.id.btnClip)
        toastIs("Ainda não há vídeo da câmera para salvar.")
        tap(R.id.btnPhoto)
        toastIs("Ainda não há imagem da câmera para fotografar.")
        s.activity.captures.onBrake()
        s.advance(12_000)
        assertEquals(0, gallery.items.size)
    }

    @Test fun semEspacoNaoDeixaArquivoPelaMetade() {
        s.attachVideo(stream)
        s.watch(stream, 2)
        gallery.full = true
        tap(R.id.btnClip)
        toastIs("Não deu para salvar: sem espaço")
        assertEquals(0, gallery.items.size)
    }

    @Test fun antesDoAndroid10VaiParaAPastaDoApp() {
        s.attachVideo(stream)
        s.watch(stream, 3)
        val sdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 28)
        try {
            val dir = s.activity.getExternalFilesDir(Environment.DIRECTORY_DCIM)!!
            tap(R.id.btnClip)
            assertTrue(s.until { ShadowToast.getTextOfLatestToast().orEmpty().startsWith("Salvo em ${dir.path}") })
            assertEquals(90, Mp4Reader(dir.listFiles()!!.single()).samples.size)
        } finally { ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk) }
    }
}
