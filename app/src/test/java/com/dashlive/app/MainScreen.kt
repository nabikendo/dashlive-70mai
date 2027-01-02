package com.dashlive.app

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.dashlive.app.adas.AdasOverlayView
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Tablet do projeto (Galaxy Tab S9 FE, deitado) e celular (Galaxy S24 FE, deitado), em português. */
internal const val TABLET = "pt-rBR-w1280dp-h800dp-land-288dpi"
internal const val PHONE = "pt-rBR-w832dp-h384dp-land-450dpi"

/**
 * A tela principal de verdade rodando sem aparelho (Robolectric): abre a [MainActivity], anda o
 * relógio, sai e volta, desenha. Só a cena 3D (Filament) não abre aqui; o app usa a cena 2D.
 */
internal class MainScreen(
    demo: Boolean = false,
    prefs: Map<String, Any> = emptyMap(),
    action: String = Intent.ACTION_MAIN,
    /** O aparelho tem janela flutuante (o tablet e o celular do projeto têm). */
    window: Boolean = true,
) {
    private val app = RuntimeEnvironment.getApplication()
    val controller: ActivityController<MainActivity>
    val activity: MainActivity get() = controller.get()
    val road: RoadView get() = activity.findViewById(R.id.roadView)
    val overlay: AdasOverlayView get() = activity.findViewById(R.id.adasOverlay)
    /** O aviso grande da rua que está na tela agora. */
    val notice: Notice? get() = overlay.notice

    init {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, window)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        app.getSharedPreferences("dashlive", Context.MODE_PRIVATE).edit().apply {
            putBoolean("onboardingSeen", true)
            putString("lastSeenVersion", BuildConfig.VERSION_NAME)
            for ((k, v) in prefs) when (v) {
                is Boolean -> putBoolean(k, v)
                is Int -> putInt(k, v)
                is Float -> putFloat(k, v)
                is String -> putString(k, v)
            }
        }.commit()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> deaths += e } // o app põe o dele na frente e chama este
        controller = Robolectric.buildActivity(MainActivity::class.java, Intent(action).putExtra("roadDemo", demo)).setup()
        advance(300)
        checkThreads()
    }

    private companion object {
        /** Erros em segundo plano, que no aparelho fechariam o app. Ficam para o teste seguinte: a thread pode morrer depois do dela. */
        val deaths = ConcurrentLinkedQueue<Throwable>()

        fun checkThreads() {
            val e = deaths.poll() ?: return
            deaths.clear()
            throw AssertionError("uma thread do app morreu com erro (talvez ainda a do teste anterior)", e)
        }
    }

    /** Anda o relógio do app (sem esperar de verdade). */
    fun advance(ms: Long) = repeat((ms / 50).toInt().coerceAtLeast(1)) {
        shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
    }

    /** Espera (de verdade, até [timeoutMs]) algo que depende de outra thread, andando o relógio do app. */
    fun until(timeoutMs: Long = 5000, cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            if (cond()) return true
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        return cond()
    }

    /** O app vai para trás (Home, outro app na frente) e depois volta. */
    fun leave() { controller.pause().stop() }
    fun comeBack() { controller.start().resume() }

    fun close() {
        controller.pause().stop().destroy()
        checkThreads()
    }

    /** O serviço de localização da tela: cada contexto tem o seu aqui, e o app pede o GPS ao da Activity. */
    private val location get() = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    /** Uma posição do GPS, entregue como o Android entrega (só chega se o app pediu o GPS). */
    fun gps(lat: Double, lon: Double, kmh: Float, bearing: Float? = null) {
        shadowOf(location).simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = lat; longitude = lon; speed = kmh / 3.6f; accuracy = 5f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            bearing?.let { this.bearing = it }
        })
        advance(50)
    }

    /** O app está recebendo o GPS agora? */
    val gpsRequested: Boolean
        get() = shadowOf(location).getLocationRequests(LocationManager.GPS_PROVIDER).isNotEmpty()

    /** Último diálogo aberto e ainda na tela. */
    val dialog: Dialog? get() = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    /** Tudo o que há no diálogo aberto. */
    fun views(): List<View> = all(dialog!!.window!!.decorView)
    /** O texto, botão ou caixa do diálogo que começa com [text]. */
    inline fun <reified T : TextView> item(text: String): T = views().filterIsInstance<T>().firstOrNull { it.text.startsWith(text) }
        ?: throw AssertionError("não achei '$text' em ${views().filterIsInstance<TextView>().map { it.text }}")
    /** Toca num dos botões de baixo do diálogo (`AlertDialog.BUTTON_…`). */
    fun press(which: Int) { (dialog as AlertDialog).getButton(which).performClick(); advance(200) }

    /** O texto de uma parte da tela. */
    fun text(id: Int): String = activity.findViewById<TextView>(id).text.toString()
    fun tap(id: Int) { activity.findViewById<View>(id).performClick(); advance(200) }

    /** Desenha a tela inteira (sem os diálogos) num bitmap. */
    fun draw(): Bitmap = draw(activity.window.decorView)

    private fun draw(v: View): Bitmap =
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }

    /** Guarda a imagem da tela em `app/build/telas/<name>.png`, para conferir com os olhos. */
    fun save(name: String): Bitmap = draw().also { store(it, name) }

    /** Guarda o diálogo aberto; se ele rola, com tudo o que só se vê rolando. */
    fun saveDialog(name: String) {
        val decor = dialog!!.window!!.decorView
        val long = all(decor).filterIsInstance<ScrollView>().mapNotNull { it.getChildAt(0) }.maxByOrNull { it.height }?.takeIf { it.height > decor.height }
        val bmp = draw(long ?: decor)
        store(Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.rgb(0x1C, 0x1C, 0x1E)); drawBitmap(bmp, 0f, 0f, null) } }, name)
    }

    private fun store(bmp: Bitmap, name: String) {
        val dir = File(System.getProperty("dashlive.telas") ?: "build/telas").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/**
 * A200 de mentira: responde aos comandos HTTP que o app usa (`getdeviceattr`, `getdvrstate`,
 * `setwifistream`) e guarda os pedidos. Use [address] como "IP da câmera" nos ajustes (`ip`).
 */
internal class FakeCamera : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val address = "127.0.0.1:${server.localPort}"
    /** Lentes pedidas, em ordem: true = traseira. */
    val lenses: MutableList<Boolean> = Collections.synchronizedList(ArrayList())
    @Volatile var rear = false
    @Volatile var recording = true
    @Volatile var rearConnected = true
    /** Segura a resposta da troca de lente até alguém soltar (câmera lenta). */
    @Volatile var hold: CountDownLatch? = null

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { s.use { answer(it.getInputStream().bufferedReader().readLine().orEmpty(), it.getOutputStream()) } }
            }
        }
    }

    private fun answer(request: String, out: java.io.OutputStream) {
        val result = when {
            "setwifistream.cgi" in request -> {
                rear = "&-sensor=1" in request
                lenses += rear
                hold?.await(10, TimeUnit.SECONDS)
                "{}"
            }
            "getdvrstate.cgi" in request ->
                """{"rec":"${if (recording) 1 else 0}","backcam":"${if (rearConnected) 1 else 0}","sensor":"${if (rear) 1 else 0}","parking":"0","timelapse":"0"}"""
            "getdeviceattr.cgi" in request -> """{"name":"70mai A200"}"""
            else -> "{}"
        }
        val body = """{"ResultCode":"0","ResultMessage":"","Result":$result}"""
        out.write("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
        out.flush()
    }

    override fun close() = server.close()
}
