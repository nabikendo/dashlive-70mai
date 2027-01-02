package com.dashlive.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.dashlive.app.LiveVideo.State
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.databinding.ActivityMainBinding
import java.util.concurrent.Executors

/**
 * Vídeo ao vivo da 70mai A200 (DR2210, chip HiSilicon) e a Estrada.
 * Endereço achado no app oficial: rtsp://192.168.0.1:554/livestream/12
 * (12 = canal principal; 13 = segundo canal).
 *
 * Aqui fica só a tela: monta as partes, diz a elas quando o app entra e sai, e cuida da barra, dos cartões e da
 * tela cheia. O vídeo está em [LiveVideo], a Estrada em [RoadScreen], o Wi-Fi da câmera em [CameraWifi], o carro
 * em [CarPanel] e os ajustes em [SettingsDialog].
 */
class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    internal val prefs by lazy { getSharedPreferences("dashlive", Context.MODE_PRIVATE) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())

    // criados no onCreate (nunca em inicializador de campo: prefs/contexto ainda não existem)
    internal lateinit var config: AdasConfig
    internal lateinit var look: ScreenLook
    internal lateinit var info: InfoDialogs
    private lateinit var settings: SettingsDialog
    private lateinit var updates: UpdateCard
    internal lateinit var source: CameraSource
    internal lateinit var lens: LensControl
    private lateinit var wifi: CameraWifi
    private lateinit var cameraState: CameraState
    internal lateinit var cameras: CameraMenu
    internal lateinit var video: LiveVideo
    internal lateinit var captures: Captures
    internal lateinit var road: RoadScreen
    internal lateinit var car: CarPanel

    /** O app está na frente (entre onStart e onStop). */
    private var visible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = AdasConfig(prefs)
        look = ScreenLook(this, prefs)
        info = InfoDialogs(this, prefs, ::toast) { "Motor de vídeo: ${video.engineName}\nTela: ${look.offeredRates().joinToString("/") { "$it Hz" }}" }
        info.installCrashLogger()
        look.applyPrivacy()
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        look.applyGlass(listOf(b.statusCard, b.infoCard, b.carCard, b.updateCard))
        look.hideSystemBars(b.root)
        setUpCamera()
        captures = Captures(this, video, handler, ::toast)
        road = RoadScreen(
            this, b, prefs, handler, config, source, video, lens, cm, ::toast,
            onChanged = ::onRoadChanged, onDay = ::applyBrightness, onBrake = { captures.onBrake() },
        )
        car = CarPanel(
            this, b, prefs, handler, ::toast,
            // carro ligado (o OBD conectou): abre a Estrada sozinha, se a opção estiver ligada
            onConnected = { if (prefs.getBoolean("autoRoad", true)) road.show() },
            onSpeed = road::onCarSpeed, onLights = road::onCarLights, onTurn = lens::onTurnSignal, onAlert = road::onCarAlert,
        )
        settings = SettingsDialog(this)
        updates = UpdateCard(this, b, cm, phone = { phone }, toast = ::toast)
        setUpLayout()
        setUpButtons()
        refreshInfo()
        look.applyRefreshRate()
        handler.post { info.showLastCrash() }
        handler.post { look.maybeLock() }
        handler.post { info.onboardingOrNews() }
        // A cena ao redor do carro é a tela principal. Sem detecção ela fica limpa (nada inventado); o vídeo
        // grande está a um toque no botão Estrada/Vídeo da barra de baixo.
        if (prefs.getBoolean("startRoad", true) && !source.phoneCam && intent.action !in listOf(OPEN_CAMERAS, OPEN_SETTINGS)) road.show()
        handler.post { openShortcut(intent) }
    }

    private fun setUpCamera() {
        source = CameraSource(prefs)
        // câmera do celular: pelo teste (--ez phoneCam true) ou pelo menu Câmeras (guardado até trocar)
        source.phoneCam = (BuildConfig.DEBUG && intent.getBooleanExtra("phoneCam", false)) || prefs.getBoolean("phoneCamTest", false)
        wifi = CameraWifi(cm, handler, source, onCamera = ::onCameraWifi, onOther = ::onOtherWifi, onLost = ::onWifiLost)
        lens = LensControl(
            prefs, worker = Executors.newSingleThreadExecutor(),
            command = { rear -> val ip = source.address; val net = wifi.network; { CameraApi.setLens(ip, rear, net) } },
            onSwitch = { road.onLensSwitch() },
        )
        cameraState = CameraState(handler, source, lens, b.liveText)
        cameras = CameraMenu(
            this, prefs, source, lens, cameraState, ::toast,
            onChanged = { refreshInfo(); video.start(); road.refresh() },
            onAlternating = {
                refreshInfo()
                video.start() // a transmissão começa na lente escolhida; depois a alternância segue
                if (config.anyOn) toast("Os avisos de colisão e de faixa só funcionam enquanto a frontal está na tela.")
            },
        )
        video = LiveVideo(
            this, b, prefs, handler, source, lens, SecondVideo(this, b, handler, source),
            allowed = { visible && (source.phoneCam || !wifi.elsewhere) },
            name = cameras::name, onState = ::showState,
            onSize = { w, h -> b.roadView.setVideoSize(w, h); b.adasOverlay.setVideoSize(w, h) },
        )
    }

    private fun setUpButtons() {
        b.btnRoad.setOnClickListener { road.toggle() }
        // segurar o botão Estrada: reproduz uma viagem gravada (ou para a reprodução)
        b.btnRoad.setOnLongClickListener { road.trips.show(); true }
        b.btnChannel.setOnClickListener { cameras.show() }
        b.btnPhoto.setOnClickListener { captures.photo() }
        b.btnClip.setOnClickListener { captures.clip() }
        b.btnReload.setOnClickListener { video.start() }
        b.btnFullscreen.setOnClickListener { setFullscreen(true) }
        b.btnExitFs.setOnClickListener { setFullscreen(false) }
        b.playerView.setOnClickListener { if (fullscreen) setFullscreen(false) }
        onBackPressedDispatcher.addCallback(this, exitFullscreenOnBack)
        b.btnSettings.setOnClickListener { settings.show() }
        b.btnAuto.setOnClickListener { openAndroidAuto() }
        b.btnDiag.setOnClickListener { runDiagnostics() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openShortcut(intent)
    }

    /** Atalhos do ícone: Estrada / Câmeras / Ajustes. */
    private fun openShortcut(intent: Intent?) {
        when (intent?.action) {
            OPEN_ROAD -> road.show()
            OPEN_CAMERAS -> cameras.show()
            OPEN_SETTINGS -> settings.show()
        }
    }

    /** Dobrável/janela redimensionada: o layout acompanha sem reiniciar o vídeo. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyCompactLayout()
        look.applyRefreshRate()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        road.onStart()
        car.start()
        showState(State.CONNECTING, "Procurando a câmera", "Conecte o aparelho ao $WIFI_NAME")
        wifi.start()
        // Alguns aparelhos não avisam que o Wi-Fi está pronto: tenta mesmo assim depois de 4 s
        handler.postDelayed({ video.startIfIdle() }, 4000)
        if (prefs.getBoolean("autoUpdateCheck", true)) updates.checkOnOpen()
    }

    override fun onStop() {
        super.onStop()
        visible = false
        captures.onStop()
        handler.removeCallbacksAndMessages(null)
        cameraState.stop()
        lens.stop()
        video.stop()
        road.onStop()
        car.stop()
        wifi.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        road.close()
        lens.close()
        captures.close()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            Gps.REQUEST -> if (granted) road.syncGps()
            LiveVideo.REQUEST -> if (granted) video.start()
            CarPanel.REQUEST -> car.onPermission(granted)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        settings.onActivityResult(requestCode, resultCode, data)
    }

    // ---------------------------------------------------------------- Wi-Fi da câmera

    private fun onCameraWifi() {
        b.statusCard.setOnClickListener(null)
        b.overlay.setOnClickListener(null)
        b.overlay.isClickable = false
        road.searching = true
        refreshInfo()
        video.start()
    }

    /** Wi-Fi que não é a câmera: não adianta tentar o vídeo (antes ficava batendo no roteador de casa). */
    private fun onOtherWifi() {
        road.searching = false
        stopVideo("Fora do Wi-Fi da câmera", "O aparelho está em outra rede Wi-Fi (o Android prefere a que tem internet). Toque aqui para escolher o $WIFI_NAME")
        // Toque no aviso abre o painel de Wi-Fi do Android por cima do app
        b.overlay.setOnClickListener { openWifiPanel() }
        b.statusCard.setOnClickListener { openWifiPanel() }
    }

    private fun onWifiLost() = stopVideo("Câmera desconectada", "Conecte o aparelho ao $WIFI_NAME")

    private fun stopVideo(title: String, subtitle: String) {
        lens.available = false // fora da rede dela, 192.168.0.1 pode ser outro aparelho
        lens.stop()
        video.stop()
        showState(State.ERROR, title, subtitle)
    }

    private fun openWifiPanel() {
        val panel = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
        runCatching { startActivity(Intent(panel)) }
    }

    // ---------------------------------------------------------------- estado na tela

    private fun showState(state: State, title: String, subtitle: String) {
        b.title.text = title
        b.subtitle.text = subtitle
        b.dot.setBackgroundResource(
            when (state) {
                State.LIVE -> R.drawable.bg_ok_dot
                State.CONNECTING -> R.drawable.bg_warn_dot
                State.ERROR -> R.drawable.bg_live_dot
            }
        )
        b.overlay.text = "$title\n$subtitle"
        b.livePill.visibility = if (state == State.LIVE) View.VISIBLE else View.GONE
        if (state == State.LIVE) cameraState.start() else { cameraState.stop(); road.onNoVideo() }
        showOverlay()
    }

    /**
     * O estado por cima do vídeo. Ao vivo não precisa; na Estrada do tablet já está no cartão; e numa viagem
     * gravada a câmera não interessa.
     */
    private fun showOverlay() {
        val live = b.livePill.visibility == View.VISIBLE
        b.overlay.visibility = if (live || road.trips.replaying || (road.open && !phone)) View.GONE else View.VISIBLE
    }

    private fun refreshInfo() {
        b.mainLabel.text = cameras.name()
        b.valChannel.text = cameras.name()
    }

    /** Endereço, motor de vídeo e versão: ficam em Ajustes → Sobre (não poluem a tela principal). */
    internal fun aboutLines(): List<Pair<String, String>> = listOf(
        "Endereço" to (if (source.customUrl.isBlank()) source.address else "personalizado"),
        "Motor de vídeo" to video.engineName,
        "Versão do app" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "Pacote" to packageName,
        "Aparelho" to "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}",
        "Tela" to (look.offeredRates().takeIf { it.isNotEmpty() }
            ?.joinToString("/") { "$it Hz" } ?: "taxa única"),
        "Licença" to "MIT",
        "Código" to "github.com/${BuildConfig.UPDATE_REPO}",
    )

    /** A Estrada abriu ou fechou, ou uma viagem gravada começou ou acabou. */
    private fun onRoadChanged() {
        b.lblRoad.text = if (road.open) "Vídeo" else "Estrada"
        b.btnRoad.contentDescription = if (road.open) "Vídeo ao vivo grande" else "Estrada: cena ao redor do carro"
        // botão destacado enquanto a Estrada está aberta (sabe-se onde está sem ler o rótulo)
        b.btnRoad.setBackgroundResource(if (road.open) R.drawable.bg_rail_active else R.drawable.bg_press)
        applyBrightness()
        styleOverlay()
        showOverlay()
    }

    private fun applyBrightness() = look.applyBrightness(nightRoad = road.open && !road.day)

    internal fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- tela cheia, celular e barra

    private var fullscreen = false
    /** Em tela cheia, o "voltar" do sistema sai da tela cheia em vez de fechar o app. */
    private val exitFullscreenOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setFullscreen(false)
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        exitFullscreenOnBack.isEnabled = on
        b.dock.visibility = if (on) View.GONE else View.VISIBLE
        b.btnExitFs.visibility = if (on) View.VISIBLE else View.GONE
        applyCompactLayout()
    }

    /**
     * Celular (tela menor que 600 dp, ex.: S24 FE): a cena/vídeo em tela cheia e a barra de baixo
     * só com ícones (Estrada/Vídeo, Câmeras, Foto, Salvar 30 s, Reconectar, Tela cheia, Ajustes). Os cartões flutuantes
     * somem; OBD, diagnóstico, atualização e Android Auto ficam nos Ajustes → Outros. No tablet os
     * cartões de vidro flutuam à direita e a barra mostra os nomes. No build de teste dá para ver
     * o modo celular no tablet: `--ez phoneUi true`.
     */
    private var phone = false

    private fun setUpLayout() {
        applyCompactLayout()
        for (bar in listOf(b.dock, b.sideActions)) {
            for (i in 0 until bar.childCount) (bar.getChildAt(i) as? LinearLayout)?.let { dockFeel(it) }
        }
    }

    private fun applyCompactLayout() {
        phone = resources.configuration.smallestScreenWidthDp < 600 || (BuildConfig.DEBUG && intent.getBooleanExtra("phoneUi", false))
        val d = resources.displayMetrics.density
        // cartões flutuantes só no tablet; no celular a cena/vídeo manda na tela
        b.sidePanel.visibility = if (phone || fullscreen) View.GONE else View.VISIBLE
        b.mainLabel.visibility = if (phone || fullscreen) View.GONE else View.VISIBLE
        // o painel da Estrada fica acima da barra de baixo ou, em tela cheia, do botão de sair
        b.roadView.toggleLift = (if (fullscreen) 72f else if (phone) 92f else 112f) * d
        b.roadView.showClock = fullscreen
        // barra de baixo: no celular ou em janela estreita, botões só com ícone (o nome fica na descrição de
        // acessibilidade) e relógio menor ou nenhum, para caber na largura
        val window = resources.configuration.screenWidthDp
        val icons = phone || window < 980
        val slim = ((window - 180) / 7).coerceIn(44, 64)
        for (i in 0 until b.dock.childCount) {
            val btn = b.dock.getChildAt(i) as? LinearLayout ?: continue
            btn.layoutParams = btn.layoutParams.apply { width = ((if (icons) slim else if (btn == b.btnRoad) 152 else 104) * d).toInt() }
            for (k in 0 until btn.childCount) (btn.getChildAt(k) as? TextView)?.visibility = if (icons) View.GONE else View.VISIBLE
        }
        b.clock.textSize = if (icons) 16f else 22f
        b.clock.visibility = if (window < 490) View.GONE else View.VISIBLE
        (b.dock.layoutParams as FrameLayout.LayoutParams).bottomMargin = ((if (phone) 8 else 16) * d).toInt()
        b.dock.requestLayout()
        styleOverlay()
    }

    /**
     * Toque nos botões da barra: vibração curta e o botão "afunda" um pouco enquanto pressionado
     * (resposta imediata, antes de a ação terminar).
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun dockFeel(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).start()
                    if (prefs.getBoolean("vibrateButtons", true)) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    /**
     * O estado do vídeo: grande, no meio, sem a Estrada; com ela (só no celular, ver [showOverlay]), uma pílula no
     * canto do selo "AO VIVO", que não aparece junto. Assim não cobre o painel nem os avisos.
     */
    private fun styleOverlay() {
        val d = resources.displayMetrics.density
        val lp = b.overlay.layoutParams as FrameLayout.LayoutParams
        if (road.open) {
            lp.gravity = Gravity.TOP or Gravity.START
            lp.setMargins((16 * d).toInt(), (14 * d).toInt(), 0, 0)
            b.overlay.maxWidth = (290 * d).toInt()
            b.overlay.ellipsize = TextUtils.TruncateAt.END
            b.overlay.textSize = 13f
            b.overlay.maxLines = 2
            b.overlay.setBackgroundResource(R.drawable.bg_pill)
            b.overlay.setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        } else {
            lp.gravity = Gravity.CENTER
            lp.setMargins(0, 0, 0, 0)
            b.overlay.maxWidth = (420 * d).toInt()
            b.overlay.ellipsize = null
            b.overlay.textSize = 18f
            b.overlay.maxLines = Int.MAX_VALUE
            b.overlay.background = null
            b.overlay.setPadding(0, 0, 0, 0)
        }
        b.overlay.layoutParams = lp
    }

    // ---------------------------------------------------------------- o que os Ajustes mudam

    /** Endereço da câmera digitado nos Ajustes: só reconecta o vídeo se mudou algo. */
    internal fun setCamera(ip: String, url: String, tcp: Boolean) {
        if (ip == source.ip && url == source.customUrl && tcp == source.forceTcp) return
        source.ip = ip; source.customUrl = url; source.forceTcp = tcp
        refreshInfo(); video.start()
    }

    internal fun resetCamera() { source.reset(); refreshInfo(); video.start() }

    /** Os avisos mudaram: GPS, detecção e câmera de ré acompanham. */
    internal fun onWarningsChanged() { lens.onAutoRearChanged(); road.onWarningsChanged() }

    /** A aparência mudou (também num backup importado). */
    internal fun onLookChanged() {
        look.applyPrivacy()
        look.applyGlass(listOf(b.statusCard, b.infoCard, b.carCard, b.updateCard))
        look.applyRefreshRate()
        applyBrightness()
    }

    internal fun checkForUpdate() = updates.check(manual = true)

    // ---------------------------------------------------------------- diagnóstico e Android Auto

    internal fun runDiagnostics() {
        toast("Testando a câmera… leva uns 20 segundos")
        val target = source.address
        Thread {
            val r = Diagnostics.run(target)
            runOnUiThread { if (!isFinishing && !isDestroyed) showDiagnostics(r) }
        }.start()
    }

    private fun showDiagnostics(r: Diagnostics.Result) {
        AlertDialog.Builder(this)
            .setTitle("Diagnóstico da câmera")
            .setView(info.textView(r.report, 13f, mono = true))
            .setNegativeButton("Fechar", null)
            .setNeutralButton("Copiar / compartilhar") { _, _ -> info.shareDiagnostic(r.report) }
            .apply {
                r.workingUrl?.let { url ->
                    setPositiveButton("Usar e conectar") { _, _ -> source.customUrl = url; refreshInfo(); video.start() }
                }
            }
            .show()
    }

    /**
     * Android Auto no tablet é feito pelo app Open Headunit (projeto separado, licença AGPL).
     * O DashLive só o abre; sem ele instalado, mostra o caminho para baixar.
     */
    internal fun openAndroidAuto() {
        packageManager.getLaunchIntentForPackage(HEADUNIT_PKG)?.let { startActivity(it); return }
        AlertDialog.Builder(this)
            .setTitle("Android Auto no tablet")
            .setMessage(
                "O Android Auto roda pelo app Open Headunit, que ainda não está instalado.\n\n" +
                    "1. Baixe o .apk em github.com/andreknieriem/open-headunit (aba Releases) e instale.\n" +
                    "2. Instale o app Android Auto no celular e ligue o celular ao tablet por cabo USB.\n" +
                    "3. Volte aqui e toque em Android Auto: o DashLive abre o Open Headunit."
            )
            .setPositiveButton("Abrir página de download") { _, _ -> info.open("https://github.com/andreknieriem/open-headunit/releases/latest") }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private companion object {
        const val WIFI_NAME = "Wi-Fi 70mai Dash Cam A200-…"
        const val HEADUNIT_PKG = "com.andrerinas.headunitrevived"
        const val OPEN_ROAD = "com.dashlive.app.OPEN_ROAD"
        const val OPEN_CAMERAS = "com.dashlive.app.OPEN_CAMERAS"
        const val OPEN_SETTINGS = "com.dashlive.app.OPEN_SETTINGS"
    }
}
