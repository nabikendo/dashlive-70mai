package com.dashlive.app

import android.app.Activity
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.adas.AdasState
import com.dashlive.app.adas.FcwLevel
import com.dashlive.app.databinding.ActivityMainBinding
import java.io.File
import java.util.Calendar

/**
 * A Estrada: abre e fecha a cena, roda o laço que olha o vídeo, anda no mapa, dá os avisos da rua e cuida do
 * que só serve a ela (GPS, dia e noite, viagens gravadas, demonstração). Com a Estrada fechada o laço continua
 * se os avisos de colisão ou de faixa estiverem ligados: aí só há som, sem desenho.
 */
internal class RoadScreen(
    private val a: Activity,
    private val b: ActivityMainBinding,
    private val prefs: SharedPreferences,
    private val handler: Handler,
    private val config: AdasConfig,
    private val source: CameraSource,
    private val video: LiveVideo,
    private val lens: LensControl,
    private val cm: ConnectivityManager,
    private val toast: (String) -> Unit,
    /** Abriu ou fechou, ou uma viagem gravada começou ou acabou. */
    private val onChanged: () -> Unit,
    /** A cena passou para o dia ou para a noite. */
    private val onDay: () -> Unit,
    /** O aviso de colisão mandou frear. */
    private val onBrake: () -> Unit,
    /** Sem internet para baixar um mapa. */
    private val noInternet: (retry: () -> Unit) -> Unit,
) {
    /** A cena está na tela. */
    var open = false
        private set
    /** O app está na frente (entre [onStart] e [onStop]). */
    private var visible = false

    /** Bipes e voz. */
    val sounds = Sounds(a, config, onNoVoice = { toast("Este aparelho não tem uma voz em português instalada. Os avisos continuam com bipes.") })
    /** Detector, objetos acompanhados e avisos de colisão e de faixa. */
    val vision = RoadVision(a, config, sounds, onObjects = ::onObjects, onProblem = { if (open) b.roadView.message = it })
    /** Rua, limite e o que vem à frente. */
    private val map = RoadMap(
        load = { lat, lon -> OsmClient.load(a, cm, lat, lon) },
        post = { a.runOnUiThread(it) },
        nanos = { SystemClock.uptimeMillis() * 1_000_000L },
    )
    /** Gravação e reprodução das viagens. */
    val trips = Trips(a, handler, onPoint = ::onReplayPoint, onChanged = ::onReplayChanged, toast = toast)
    private val gps = Gps(a, ::onFix)
    private val lastPosition by lazy { LastPosition(a) }
    /** Avisos grandes da rua: radar, limite, curva, lombada, PARE e o carro da frente que andou. */
    private val notices = RoadNotices()

    init {
        b.road3d.route = map.route
        b.road3d.source = b.roadView
        b.road3d.onError = { msg ->
            scene3dOk = false
            showScene()
            toast("A Estrada 3D não abriu neste aparelho ($msg). Usando a cena desenhada.")
        }
        // câmera do celular (teste): abre no modo 2D com o vídeo, em tamanho grande
        b.roadView.style = if (source.phoneCam || prefs.getString("roadStyle", "scene") == "video") RoadView.Style.VIDEO else RoadView.Style.SCENE
        b.roadView.onStyleChange = { s ->
            prefs.edit().putString("roadStyle", if (s == RoadView.Style.VIDEO) "video" else "scene").apply()
            showScene()
        }
        b.roadView.onDayButton = {
            val next = when (prefs.getString("roadDay", "auto")) { "auto" -> "day"; "day" -> "night"; else -> "auto" }
            prefs.edit().putString("roadDay", next).apply()
            updateDay()
        }
        vision.adas.listener = {
            b.adasOverlay.show(it)
            if (it.fcw.level == FcwLevel.CRITICAL && config.brakeClip) onBrake()
        }
        b.adasOverlay.distanceOf = b.roadView::distanceOf
    }

    // ---------------------------------------------------------------- abrir, fechar, sair e voltar

    fun show() { if (!open) toggle() }

    fun toggle() {
        open = !open
        trips.recording = open
        if (!open) trips.stop()
        if (open) vision.dumpNext = BuildConfig.DEBUG
        refresh()
        onChanged()
    }

    /** O que a cena mostra recomeça do zero: abriu, fechou, ou a lente ou a fonte do vídeo mudou. */
    fun refresh() {
        b.roadView.clear()
        showScene()
        showHint()
        syncGps()
        restart()
    }

    /** Pode aparecer vídeo da câmera a qualquer momento? Fora do Wi-Fi dela, não. */
    var searching = true
        set(on) {
            field = on
            if (!demo) showHint()
        }

    /** O que dizer enquanto o detector ainda não viu nada. */
    private fun showHint() {
        if (open) b.roadView.message = when {
            !searching && !demo -> null // o aviso de Wi-Fi já está na tela
            video.native -> "Procurando veículos…"
            else -> "Com este vídeo não dá para detectar os veículos"
        }
    }

    fun onStart() {
        visible = true
        sounds.prepare()
        route?.start()
        restart()
        syncGps()
        trips.onStart()
        showScene()
    }

    /** O [handler] já foi esvaziado pela tela. */
    fun onStop() {
        visible = false
        trips.onStop()
        syncGps()
        b.road3d.stop()
        map.route.pause() // na volta, rua e limite só valem com uma posição nova
    }

    fun close() {
        b.road3d.destroy()
        vision.close()
        sounds.close()
        trips.close()
    }

    /** Liga o laço com a Estrada aberta ou com um aviso ligado; sem aviso ligado, limpa o que estava na tela. */
    fun restart() {
        handler.removeCallbacks(tick)
        if (visible && (open || config.anyOn)) handler.post(tick)
        if (!config.anyOn) clearWarnings()
    }

    /** O vídeo parou: o que estava na cena já não está na frente do carro. */
    fun onNoVideo() {
        if (demo) return
        b.roadView.clear()
        clearWarnings()
    }

    /** A lente vai mudar: o que a outra viu não vale mais para os avisos. */
    fun onLensSwitch() { if (!demo) clearWarnings() }

    private fun clearWarnings() {
        lead = null
        b.adasOverlay.show(AdasState.NONE)
        vision.reset()
    }

    /** Os avisos mudaram nos Ajustes. */
    fun onWarningsChanged() { sounds.prepare(); syncGps(); restart() }

    // ---------------------------------------------------------------- cena: 3D, desenhada ou sobre o vídeo

    /** O 3D (Filament) abriu neste aparelho; se falhar, fica a cena desenhada. */
    private var scene3dOk = true

    /** O app está numa janela flutuante: só cabem o vídeo e os avisos. O laço e os sons são os mesmos. */
    var floating = false
        set(on) {
            if (field == on) return
            field = on
            b.adasOverlay.small = on
            showScene()
        }

    private fun showScene() {
        val scene = open && !floating
        val overVideo = b.roadView.style == RoadView.Style.VIDEO
        val on3d = scene3dOk && scene && !overVideo
        b.roadView.visibility = if (scene) View.VISIBLE else View.GONE
        b.adasOverlay.visibility = if (open || floating) View.VISIBLE else View.GONE
        video.cover = scene && overVideo
        b.adasOverlay.overVideo = overVideo && !floating
        b.road3d.visibility = if (on3d) View.VISIBLE else View.GONE
        b.roadView.scene3d = on3d
        if (open) updateDay()
        if (on3d && visible) b.road3d.start() else b.road3d.stop()
    }

    private var dayCheckedAt = 0L
    /** O sol está alto de verdade (hora e lugar), seja qual for o botão dia/noite da cena. */
    private var sunUp = true
    /** A cena está de dia. */
    val day: Boolean get() = b.road3d.day

    private fun updateDay() {
        dayCheckedAt = SystemClock.elapsedRealtime()
        val mode = prefs.getString("roadDay", "auto")
        sunUp = lastPosition.get()?.let { (lat, lon) -> Sun.isDay(lat, lon, System.currentTimeMillis()) }
            ?: (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..17)
        val day = when (mode) { "day" -> true; "night" -> false; else -> sunUp }
        b.road3d.day = day
        b.roadView.dayLabel = when (mode) {
            "day" -> "Dia ☀"
            "night" -> "Noite ☾"
            else -> if (day) "Auto ☀" else "Auto ☾"
        }
        onDay()
    }

    // ---------------------------------------------------------------- laço

    private val tick = object : Runnable {
        override fun run() {
            if (!open && !config.anyOn) return
            if (open) drive()
            if (demo) playDemo() else look()
            handler.postDelayed(this, 80)
        }
    }

    /** Anda no mapa e atualiza a rua, o limite, os avisos da rua e os sons deles. */
    private fun drive() {
        val now = SystemClock.elapsedRealtime()
        if (now - dayCheckedAt > 60_000) updateDay()
        // anda no mapa aqui também, e não só na cena 3D: no estilo "sobre o vídeo" o 3D está parado
        val speed = b.roadView.speedKmh
        map.advance(speed)
        val road = map.route.info
        // na reprodução de uma viagem a velocidade é a gravada, mas a câmera mostra o agora: não combinam
        val live = !trips.replaying
        val front = lead?.takeIf { live && config.leadMoved && now - leadAt < 1500 }
        val n = notices.update(now, speed, road, front, stopSign = live && vision.stopAhead)
        b.adasOverlay.notice = n.notice
        for (c in n.cues) if (c.beep == Beep.LEAD_MOVED || config.speedSounds) sounds.play(c)
        b.roadView.limitKmh = road?.limitKmh
        b.roadView.overLimit = notices.overLimit
        b.roadView.street = listOfNotNull(
            if (heat() >= 3) "aparelho quente, detecção reduzida" else null,
            road?.streetText ?: map.status,
        ).joinToString(" • ").ifEmpty { null }
        b.roadView.ahead = road?.aheadText
        // teste: o carro "anda sozinho" pela rua do mapa; pede mais mapa quando sai da área
        if (demo && route == null && SystemClock.uptimeMillis() % 3000 < 90) map.route.carLatLon()?.let { map.feed(it.first, it.second) }
        // sem posição nova (túnel, garagem): não mostra velocidade velha
        if (gps.lost && !carFresh && !trips.replaying) b.roadView.speedKmh = null
    }

    /** Distância (m) do carro da frente e quando foi vista. */
    private var lead: Float? = null
    private var leadAt = 0L

    private var hotTick = 0
    private var economyTick = 0

    /** Pega um quadro do vídeo e manda analisar, sem travar a tela. */
    private fun look() {
        // aparelho quente: detecta em menos quadros para não travar (nível 3 = grave, 4 = crítico)
        val heat = heat()
        if (heat >= 3 && (++hotTick % (if (heat >= 4) 4 else 2)) != 0) return
        // modo economia: metade dos quadros de detecção (o vídeo continua igual)
        if (prefs.getBoolean("economyMode", false) && (++economyTick % 2) != 0) return
        // de que lente é o quadro: a de ré não alimenta os avisos, e logo depois de uma troca não se sabe
        val rear = lens.rearFrame ?: return
        val front = lens.frontSure
        if ((!open && !front) || vision.busy) return
        val bmp = video.frame(RoadVision.FRAME_W) ?: return
        val focal = if (source.phoneCam) video.focal * maxOf(bmp.width, bmp.height) else config.calibrationFPx * bmp.width / 640f
        vision.look(Frame(bmp, front, rear, source.phoneCam, focal, speed(), night = !sunUp, lights.left, lights.right))
    }

    /** O que o detector viu, já acompanhado entre quadros (os mesmos objetos do aviso de colisão). */
    private fun onObjects(objs: List<Tracked>, fps: Int, rear: Boolean) {
        if (!open) return
        lead = if (rear) null else objs.filter { it.inPath && it.confirmed }.minOfOrNull { it.distanceM }
        leadAt = SystemClock.elapsedRealtime()
        b.roadView.message = null
        b.roadView.fps = fps
        b.roadView.rearView = rear
        b.roadView.update(objs)
    }

    /** Quanto o aparelho esquentou (0 = frio ... 4 = crítico); 0 em versões antigas do Android. */
    private fun heat(): Int =
        if (Build.VERSION.SDK_INT >= 29) a.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0 else 0

    // ---------------------------------------------------------------- velocidade e luzes do carro

    /** Velocidade do seu carro para os avisos: a do OBD2 tem prioridade (mais precisa e sem atraso), depois a do GPS. */
    @Volatile private var kmh: Float? = null
    @Volatile private var kmhAt = 0L
    private var carAt = 0L
    private val carFresh: Boolean get() = carAt > 0 && SystemClock.elapsedRealtime() - carAt < 3000
    private var lights = CarPanel.Lights()

    /** Velocidade de agora (km/h); null = desconhecida ou velha (3 s). */
    fun speed(): Float? = kmh?.takeIf { SystemClock.elapsedRealtime() - kmhAt < 3000 }

    private fun setSpeed(v: Float) { kmh = v; kmhAt = SystemClock.elapsedRealtime() }

    fun onCarSpeed(v: Float) {
        carAt = SystemClock.elapsedRealtime()
        setSpeed(v)
        if (open && !trips.replaying) b.roadView.speedKmh = v
    }

    /** Motor, bateria ou tanque: aviso grande na Estrada; no vídeo, mensagem curta. */
    fun onCarAlert(alert: CarAlerts.Alert) {
        if (!config.carAlerts) return
        sounds.play(alert.cue)
        val n = alert.notice
        if (open) notices.show(n, SystemClock.elapsedRealtime()) else toast(listOfNotNull(n.title, n.detail).joinToString(". "))
    }

    /** As luzes do carro aparecem na Estrada (na demonstração são de mentira). */
    fun onCarLights(l: CarPanel.Lights) {
        lights = l
        b.roadView.lightsKnown = l.known
        if (demo) return
        b.roadView.turnLeft = l.left
        b.roadView.turnRight = l.right
        b.roadView.lowBeam = l.low
        b.roadView.highBeam = l.high
    }

    // ---------------------------------------------------------------- posição: GPS ou viagem gravada

    /** Último rumo conhecido (graus): parado, o GPS não dá rumo e a cena não deve virar de lado. */
    private var lastBearing: Float? = null

    /**
     * Liga ou desliga o GPS conforme o que está em uso agora (Estrada ou avisos). Chamar sempre que algo
     * disso mudar: assim ninguém esquece de religar. Na reprodução de uma viagem a posição vem dela.
     */
    fun syncGps() {
        if (visible && (open || config.anyOn) && !demo && !trips.replaying) { gps.start(); return }
        if (gps.on) b.roadView.speedKmh = null
        gps.stop()
    }

    private fun onFix(f: Gps.Fix) {
        lastPosition.save(f.lat, f.lon, SystemClock.elapsedRealtime())
        if (f.bearing != null) lastBearing = f.bearing
        map.onLocation(f.lat, f.lon, lastBearing)
        trips.record(f.lat, f.lon, f.kmh, f.bearing)
        if (f.kmh != null && !carFresh) {
            b.roadView.speedKmh = f.kmh
            setSpeed(f.kmh)
        }
    }

    /** A viagem gravada anda: posição, rumo e velocidade daquele dia no lugar do GPS. */
    private fun onReplayPoint(p: TripPoint) {
        p.bearing?.let { lastBearing = it } // só existe andando; parado, fica o último
        map.onLocation(p.lat, p.lon, p.bearing ?: lastBearing)
        b.roadView.speedKmh = p.speedKmh
    }

    /** A reprodução começou ou acabou: o carro muda de lugar de repente, então tudo recomeça do zero. */
    private fun onReplayChanged() {
        if (trips.replaying) show()
        lastBearing = null
        map.route.forget()
        b.roadView.speedKmh = null
        syncGps()
        onChanged()
    }

    /** Mapas offline (Ajustes → Mapas offline…). */
    fun showOfflineMaps() = OfflineMapsDialog(
        a, cm, position = { lastPosition.get() ?: gps.lastKnown() },
        onChanged = { map.reload() }, // a Estrada pede a rua de novo (agora do mapa guardado)
        noInternet = noInternet,
    ).show()

    // ---------------------------------------------------------------- demonstração (só no build de teste)

    /** `adb shell am start ... --ez roadDemo true`: objetos de mentira, sem precisar de trânsito na frente da câmera. */
    private val demo = BuildConfig.DEBUG && a.intent.getBooleanExtra("roadDemo", false)
    private var route: DemoRoute? = null

    init { if (demo) startDemo() }

    private fun startDemo() {
        // rua do mapa sem sair do lugar: --ef mapLat -23.56 --ef mapLon -46.65 --ef mapBearing 310
        if (a.intent.hasExtra("mapLat")) {
            map.route.simulated = true
            map.onLocation(a.intent.getFloatExtra("mapLat", 0f).toDouble(), a.intent.getFloatExtra("mapLon", 0f).toDouble(), a.intent.getFloatExtra("mapBearing", 0f))
        }
        // anda pelo rota.geojson a 60 km/h, com o mapa baixado: --ez routeDemo true e
        // adb push rota.geojson /sdcard/Android/data/com.dashlive.app.debug/files/rota.geojson
        if (a.intent.getBooleanExtra("routeDemo", false)) {
            route = runCatching { RouteSim.fromGeoJson(File(a.getExternalFilesDir(null), "rota.geojson").readText())?.let(::DemoRoute) }
                .onFailure { toast("Rota não carregada: ${it.message}") }.getOrNull()
        }
    }

    private fun playDemo() {
        val t = SystemClock.uptimeMillis() / 1000f
        if (open) {
            if (route == null) b.roadView.speedKmh = 62f // com a rota, a velocidade vem da rota
            // setas e faróis de mentira: esquerda 4 s, direita 4 s, nenhuma 4 s; farol alto a cada 12 s
            val c = t % 12f
            b.roadView.turnLeft = c < 4f
            b.roadView.turnRight = c >= 4f && c < 8f
            b.roadView.highBeam = t % 24f >= 12f
            b.roadView.lowBeam = !b.roadView.highBeam
        }
        // os avisos recebem a mesma cena, a 62 km/h se não houver velocidade real
        vision.demo(DemoScene.objects(t), DemoScene.lanes(t), DemoScene.LENS, speed() ?: 62f)
    }

    /** O carro anda pela rota do arquivo. */
    private inner class DemoRoute(private val sim: RouteSim) : Runnable {
        private var startAt = 0L

        fun start() {
            startAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(this)
            handler.post(this)
        }

        override fun run() {
            val p = sim.at((SystemClock.elapsedRealtime() - startAt) / 1000.0 * RouteSim.SPEED_KMH / 3.6)
            map.onLocation(p.lat, p.lon, p.bearing)
            setSpeed(RouteSim.SPEED_KMH.toFloat())
            if (open) b.roadView.speedKmh = RouteSim.SPEED_KMH.toFloat()
            handler.postDelayed(this, 500)
        }
    }
}
