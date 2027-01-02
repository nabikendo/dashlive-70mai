package com.dashlive.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.adas.AdasEngine
import com.dashlive.app.adas.FcwLogic
import com.dashlive.app.adas.LaneSides
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Um quadro inteiro e em pé do vídeo, com o que se sabia na hora em que ele foi pego. */
internal class Frame(
    val bmp: Bitmap,
    /** Certamente da lente da frente: só assim serve para os avisos. */
    val front: Boolean,
    val rear: Boolean = false,
    /** Câmera do celular no lugar da A200. */
    val phone: Boolean = false,
    /** Distância focal (px deste quadro); 0 = a da A200. */
    val focalPx: Float = 0f,
    val kmh: Float? = null,
    val night: Boolean = false,
    val turnLeft: Boolean = false, val turnRight: Boolean = false,
)

/**
 * Os olhos da Estrada e dos avisos: passa cada quadro pelo detector, acompanha os objetos ([RoadTracker])
 * e entrega os MESMOS objetos ao aviso de colisão e ao desenho. Um quadro por vez, numa thread só; as
 * respostas saem na thread principal.
 */
internal class RoadVision(
    private val context: Context,
    private val config: AdasConfig,
    /** Objetos acompanhados, quadros analisados por segundo e se é a lente de trás. */
    private val onObjects: (objs: List<Tracked>, fps: Int, rear: Boolean) -> Unit,
    /** Por que não há detecção. */
    private val onProblem: (String) -> Unit,
) {
    val adas = AdasEngine(context, config)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val working = AtomicBoolean(false)
    @Volatile private var detector: RoadDetector? = null

    // só na thread do detector; cada lente tem o seu horizonte
    private val front = RoadTracker()
    private val rear = RoadTracker()
    private val ego = EgoSpeed()
    private var fps = 0
    private var count = 0
    private var countSince = 0L

    /** Diagnóstico de gravação ligado (Ajustes → Diagnóstico); null = desligado. */
    @Volatile var diag: DiagLog? = null
    /** Build de teste: guarda o próximo quadro, para conferir o recorte. */
    @Volatile var dumpNext = false

    /** Ainda está no quadro anterior: o de agora não precisa nem ser pego. */
    val busy: Boolean get() = working.get()

    /** Há uma placa de PARE perto. */
    val stopAhead: Boolean
        get() = detector?.stopSignSeenAt?.let { it > 0 && SystemClock.elapsedRealtime() - it < 2000 } == true

    /** Analisa um quadro. O Bitmap pode ser usado de novo quando [busy] voltar a falso. */
    fun look(f: Frame) {
        if (!working.compareAndSet(false, true)) return
        run {
            try {
                if (dumpNext) { dumpNext = false; dump(f.bmp) }
                process(f)
            } catch (e: Throwable) {
                main.post { onProblem("Falha na detecção: ${e.message}") }
            } finally {
                working.set(false)
            }
        }
    }

    private fun process(f: Frame) {
        // LDW: detecção de faixa sem modelo (funciona mesmo sem o detector), sempre no quadro inteiro
        if (f.front && config.ldwOn) {
            val small = Bitmap.createScaledBitmap(f.bmp, LDW_W, LDW_W * f.bmp.height / f.bmp.width, true)
            adas.onFrame(small, f.kmh, f.turnLeft, f.turnRight, SystemClock.uptimeMillis())
        }
        val det = detector ?: RoadDetector(context).also { detector = it }
        if (!det.available) {
            main.post { onProblem(det.error ?: "Detecção indisponível") }
            return
        }
        // uma vez o quadro inteiro, outra o centro ampliado, que vê bem mais longe; a de trás, só o inteiro
        val tracker = if (f.rear) rear else front
        val look = if (f.rear) Look.FULL else tracker.next(f.kmh)
        val seen = if (look == Look.FULL) det.detect(f.bmp) else {
            val w = f.bmp.width; val h = f.bmp.height
            val r = tracker.region(look)
            val x = (r.l * w).toInt(); val y = (r.t * h).toInt()
            val cw = (look.size * w).toInt(); val ch = (look.size * h).toInt()
            det.detect(
                Bitmap.createBitmap(f.bmp, x, y, cw, ch),
                Region(x.toFloat() / w, y.toFloat() / h, (x + cw).toFloat() / w, (y + ch).toFloat() / h),
            )
        }
        diag?.frame(SystemClock.elapsedRealtime(), if (f.phone) "celular" else if (f.rear) "a200-traseira" else "a200-frontal", f.kmh, seen, look, f.bmp)
        val lens = Lens(f.bmp.width, f.bmp.height, f.focalPx)
        track(tracker, seen, look, lens, f, if (f.phone) PHONE_DELAY_S else FcwLogic.A200_DELAY_S)
    }

    private fun track(tracker: RoadTracker, seen: List<Seen>, look: Look, lens: Lens, f: Frame, delayS: Float) {
        val now = SystemClock.uptimeMillis()
        ego.add(now, f.kmh)
        val atImage = ego.at(now - (delayS * 1000).toLong())
        val objs = tracker.update(seen, look, lens, now, atImage?.div(3.6f), f.night)
        if (f.front) adas.onObjects(objs, ego, delayS, now)
        if (now - countSince > 1000) { fps = count; count = 0; countSince = now }
        count++
        val rate = fps
        main.post { onObjects(objs, rate, f.rear) }
    }

    /** Demonstração (build de teste): objetos e faixas de mentira, sem câmera nem detector. */
    fun demo(seen: List<Seen>, lanes: LaneSides, lens: Lens, kmh: Float?) = run {
        // "noite": é só assim que o farol de mentira de quem vem de frente é levado em conta
        track(front, seen, Look.FULL, lens, Frame(BLANK, front = true, kmh = kmh, night = true), 0f)
        adas.onDemoLanes(lanes, kmh, SystemClock.uptimeMillis())
    }

    /** A imagem mudou de dono (outra lente) ou a detecção parou: o que foi visto não vale mais. */
    fun reset() = run { front.reset(); rear.reset(); adas.reset() }

    private fun run(job: () -> Unit) { if (!exec.isShutdown) exec.execute(job) }

    private fun dump(bmp: Bitmap) {
        runCatching {
            File(context.getExternalFilesDir(null), "road_frame.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    fun close() {
        adas.close()
        run { detector?.close(); detector = null }
        exec.shutdown()
    }

    companion object {
        /** Largura do quadro que o detector recebe (o vídeo da A200 tem 640×360). */
        const val FRAME_W = 640
        private const val LDW_W = 480
        /** A câmera do próprio celular quase não tem atraso. */
        private const val PHONE_DELAY_S = 0.1f
        private val BLANK: Bitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
    }
}
