package com.dashlive.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.dashlive.app.adas.Sensitivity

/**
 * Ajustes: monta o diálogo e guarda as escolhas ao tocar em "Salvar". Cada seção põe as suas linhas no [Form]
 * e devolve como guardá-las. Também cuida da busca e do backup dos ajustes em arquivo.
 */
internal class SettingsDialog(private val a: MainActivity) {
    private val prefs get() = a.prefs
    private val config get() = a.config
    private var dialog: AlertDialog? = null

    /** Fecha os Ajustes e abre outra tela. */
    private fun then(act: () -> Unit): () -> Unit = { dialog?.dismiss(); act() }

    fun show() {
        val f = Form(a, a.look.accent)
        val warnings = warnings(f)
        val street = street(f)
        val rear = rearCamera(f)
        val diagnostics = diagnostics(f)
        f.section("Sobre")
        for ((k, v) in a.aboutLines()) f.line("$k: $v")
        f.section("Mapa e viagens")
        f.note("Guarde o mapa da sua cidade para ter a rua real sem internet (o tablet no carro fica no Wi-Fi da câmera).")
        f.button("Mapas offline…", then { a.road.showOfflineMaps() })
        f.button("Viagens gravadas…", then { a.trips.show() })
        val camera = camera(f)
        val screen = screen(f)
        val security = security(f)
        val language = language(f)
        backup(f)
        help(f)
        f.section("Outros")
        f.buttons(listOf(
            "Carro (OBD2)…" to then { a.car.menu() },
            "Diagnóstico" to then { a.runDiagnostics() },
            "Verificar atualização" to then { a.checkForUpdate() },
            "Android Auto" to then { a.openAndroidAuto() },
        ))
        dialog = AlertDialog.Builder(a)
            .setTitle("Ajustes")
            .setView(f.view)
            .setPositiveButton("Salvar") { _, _ ->
                warnings(); street(); diagnostics(); rear()
                a.onWarningsChanged()
                screen(); security()
                a.onLookChanged()
                camera()
                language()
            }
            .setNeutralButton("Câmera padrão") { _, _ -> a.resetCamera() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------------------------------------------------------------- seções

    private fun warnings(f: Form): () -> Unit {
        f.section("Assistência ao motorista")
        val fcw = f.check("Aviso de colisão frontal (acima de 20 km/h)", config.fcwOn)
        val ldw = f.check("Aviso de saída de faixa (acima de 30 km/h)", config.ldwOn)
        f.note("Experimental: só com a câmera frontal. É uma ajuda, não um sistema de segurança.")
        f.label("Sensibilidade")
        val sensitivity = f.radios(
            listOf(Sensitivity.LOW to "Baixa", Sensitivity.MEDIUM to "Média", Sensitivity.HIGH to "Alta"), config.sensitivity,
        )
        val clip = f.check("Salvar o vídeo na galeria quando o aviso mandar frear", config.brakeClip)
        return {
            config.brakeClip = clip.isChecked
            config.enabled = fcw.isChecked || ldw.isChecked
            config.fcwEnabled = fcw.isChecked
            config.ldwEnabled = ldw.isChecked
            config.sensitivity = sensitivity()
        }
    }

    private fun street(f: Form): () -> Unit {
        f.section("Avisos na Estrada")
        f.note("Radar, limite de velocidade, curva, lombada e placa de PARE aparecem grandes no alto da Estrada. Radar, limite, curva e lombada dependem do mapa.")
        val speed = f.check("Som do limite de velocidade e do radar", config.speedSounds)
        val moved = f.check("Avisar quando o carro da frente andar e eu continuar parado", config.leadMoved)
        val car = f.check("Avisar motor quente, bateria fraca e tanque baixo (com o OBD2)", config.carAlerts)
        val voice = f.check("Falar os avisos em vez de bipar", config.voice)
        f.note("Colisão e saída de faixa são sempre bipe: uma frase demoraria demais.")
        val volume = f.slider(config.volume) { "Volume dos bipes e da voz: $it" }
        f.button("Ouvir um exemplo") { a.road.sounds.example(voice.isChecked, volume.progress) }
        return {
            config.speedSounds = speed.isChecked
            config.leadMoved = moved.isChecked
            config.carAlerts = car.isChecked
            config.voice = voice.isChecked
            config.volume = volume.progress
        }
    }

    private fun rearCamera(f: Form): () -> Unit {
        f.section("Câmera de ré")
        val auto = f.check("Mostrar a câmera de ré ao ligar a seta", prefs.getBoolean("autoRear", false))
        f.label("Tempo com a câmera de ré depois da seta")
        val hold = f.radios(
            listOf(0, 3, 5, 10).map { it to if (it == 0) "Só enquanto a seta está ligada" else "Mais $it s depois de apagar a seta" },
            prefs.getInt("autoRearHold", 3).takeIf { it in listOf(0, 3, 5, 10) } ?: 3, vertical = true,
        )
        f.note("Padrão: desligado. A câmera volta para a frontal quando o tempo acaba. Precisa do OBD2 para ler as setas.")
        return { prefs.edit().putBoolean("autoRear", auto.isChecked).putInt("autoRearHold", hold()).apply() }
    }

    private fun diagnostics(f: Form): () -> Unit {
        f.section("Diagnóstico")
        val record = f.check("Gravar diagnóstico (dados e fotos) para análise", a.road.vision.diag != null)
        f.note("Liga ao usar a Estrada. Guarda, a cada quadro, a fonte, a velocidade e os objetos vistos, e uma foto a cada 3 s. Fica na pasta do app (diagnostico).")
        return {
            val diag = a.road.vision.diag
            if (record.isChecked && diag == null) {
                a.road.vision.diag = DiagLog.start(a)
                a.toast(if (a.road.vision.diag != null) "Diagnóstico ligado" else "Sem armazenamento para o diagnóstico")
            } else if (!record.isChecked && diag != null) {
                a.toast("Diagnóstico salvo em: ${diag.path()}")
                a.road.vision.diag = null
            }
        }
    }

    private fun camera(f: Form): () -> Unit {
        f.section("Câmera")
        f.button("Wi-Fi da câmera…", then { a.showCameraWifi() })
        f.label("Avançado")
        val ip = f.field("IP da câmera (vazio = automático)", a.source.ip)
        val url = f.field("URL RTSP personalizada (opcional)", a.source.customUrl)
        val tcp = f.check("Forçar RTSP por TCP (use se a imagem não abrir)", a.source.forceTcp)
        return { a.setCamera(ip.text.toString().trim(), url.text.toString().trim(), tcp.isChecked) }
    }

    private fun screen(f: Form): () -> Unit {
        f.section(a.getString(R.string.std_section_screen))
        // só as taxas que o aparelho reporta
        val offered = a.look.offeredRates()
        val rate = if (offered.size >= 2) {
            f.label(a.getString(R.string.std_refresh_rate))
            f.radios((listOf(0) + offered).map { it to if (it == 0) a.getString(R.string.std_refresh_auto) else "$it Hz" }, prefs.getInt("refreshRate", 0))
        } else {
            f.note("Este aparelho oferece uma taxa de tela só (${offered.firstOrNull() ?: 60} Hz) — nada a escolher aqui.")
            val keep = prefs.getInt("refreshRate", 0);
            { keep }
        }
        fun pref(text: Int, key: String, def: Boolean) = f.check(a.getString(text), prefs.getBoolean(key, def)).let { box -> key to { box.isChecked } }
        val boxes = ArrayList<Pair<String, () -> Boolean>>()
        boxes += pref(R.string.std_economy, "economyMode", false)
        boxes += pref(R.string.std_dynamic_theme, "dynamicTheme", true)
        if (Build.VERSION.SDK_INT < 31) f.note("Tema dinâmico precisa de Android 12 ou mais novo.")
        boxes += pref(R.string.std_liquid_glass, "liquidGlass", true)
        f.note("Vidro nos cartões flutuantes sobre a cena/vídeo. No modo economia ele desliga sozinho e os cartões voltam ao grafite.")
        boxes += pref(R.string.std_start_road, "startRoad", true)
        f.note("Desligado, o app abre no vídeo grande e a Estrada fica no botão da barra de baixo.")
        if (Build.VERSION.SDK_INT >= 31 && a.floating.supported) {
            boxes += pref(R.string.std_float_on_leave, FloatingWindow.ON_LEAVE, false)
            f.note("A câmera fica pequena por cima do Waze, do Maps ou de outro app. Também abre pelo botão Câmeras.")
        }
        boxes += pref(R.string.std_screen_privacy, "screenPrivacy", false)
        boxes += pref(R.string.std_vibrate, "vibrateButtons", true)
        boxes += pref(R.string.std_night_dim, "nightDim", true)
        boxes += pref(R.string.std_auto_road, "autoRoad", true)
        boxes += pref(R.string.std_auto_update, "autoUpdateCheck", true)
        return {
            val ed = prefs.edit().putInt("refreshRate", rate())
            for ((key, on) in boxes) ed.putBoolean(key, on())
            ed.apply()
        }
    }

    private fun security(f: Form): () -> Unit {
        f.section(a.getString(R.string.std_section_security))
        val lock = f.check(a.getString(R.string.std_biometric), prefs.getBoolean("biometricLock", false))
        f.note("Desligada por padrão. Se o aparelho não tiver biometria nem senha, a trava não é aplicada.")
        return {
            prefs.edit().putBoolean("biometricLock", lock.isChecked).apply()
            if (lock.isChecked) a.look.unlock()
        }
    }

    private fun language(f: Form): () -> Unit {
        f.section(a.getString(R.string.std_section_language))
        val now = prefs.getString("language", "system") ?: "system"
        val choice = f.radios(
            listOf("system" to a.getString(R.string.std_language_system), "pt-BR" to "Português", "en" to "English (partial)"), now,
        )
        f.note(a.getString(R.string.std_language_note))
        return {
            val lang = choice()
            prefs.edit().putString("language", lang).apply()
            if (lang != now) AppCompatDelegate.setApplicationLocales(
                if (lang == "system") LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(lang)
            )
        }
    }

    private fun backup(f: Form) {
        f.section(a.getString(R.string.std_section_backup))
        f.note(a.getString(R.string.std_backup_note))
        f.button(a.getString(R.string.std_backup_export), then {
            pickFile(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "dashlive-ajustes.json"), REQ_EXPORT)
        })
        f.button(a.getString(R.string.std_backup_import), then {
            pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), REQ_IMPORT)
        })
    }

    private fun help(f: Form) {
        f.section(a.getString(R.string.std_section_help))
        f.button("Buscar nos ajustes…", then { search() })
        f.button("Novidades desta versão", then { a.info.news() })
        f.button("Permissões explicadas", then { a.info.permissions() })
        f.button("Privacidade", then { a.info.privacy() })
        f.button("Agradecimentos", then { a.info.credits() })
        f.button("Rever a introdução", then { a.info.onboarding() })
        f.button("Enviar feedback", then { a.info.feedback() })
        f.button("Compartilhar o app", then { a.info.shareApp() })
    }

    // ---------------------------------------------------------------- busca

    /** Busca em tudo o que o app faz, pelo nome ou por uma palavra parecida. */
    fun search() {
        val d = a.resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, (8 * d).toInt())
        }
        val field = EditText(a).apply { hint = "Buscar: mapa, biometria, backup…" }
        val list = ListView(a)
        box.addView(field)
        box.addView(list, LinearLayout.LayoutParams(-1, (320 * d).toInt()))
        var entries = SettingsSearch.filter("")
        val adapter = ArrayAdapter(a, android.R.layout.simple_list_item_1, entries.map { it.title }.toMutableList())
        list.adapter = adapter
        val dlg = AlertDialog.Builder(a).setTitle("Buscar nos ajustes").setView(box).setNegativeButton("Fechar", null).create()
        field.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                entries = SettingsSearch.filter(s?.toString() ?: "")
                adapter.clear(); adapter.addAll(entries.map { it.title }); adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, i, _ -> dlg.dismiss(); open(entries[i].id) }
        dlg.show()
    }

    private fun open(id: String) {
        when (id) {
            "cameras" -> a.cameras.show()
            "wifi" -> a.showCameraWifi()
            "janela" -> a.floating.open()
            "estrada" -> a.road.show()
            "viagens" -> a.trips.show()
            "mapas" -> a.road.showOfflineMaps()
            "obd" -> a.car.menu()
            "diagnostico" -> a.runDiagnostics()
            "atualizar" -> a.checkForUpdate()
            "permissoes" -> a.info.permissions()
            "privacidade" -> a.info.privacy()
            "agradecimentos" -> a.info.credits()
            "novidades" -> a.info.news()
            "feedback" -> a.info.feedback()
            "compartilhar" -> a.info.shareApp()
            "android-auto" -> a.openAndroidAuto()
            "introducao" -> a.info.onboarding()
            // o resto mora nos Ajustes (a seção certa está lá dentro)
            else -> show()
        }
    }

    // ---------------------------------------------------------------- backup em arquivo (a pessoa escolhe onde)

    private fun pickFile(intent: Intent, request: Int) {
        runCatching { @Suppress("DEPRECATION") a.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request) }
            .onFailure { a.toast("Não foi possível abrir o seletor de arquivo") }
    }

    /** O arquivo foi escolhido: exporta ou importa. */
    fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (result != Activity.RESULT_OK) return
        when (request) {
            REQ_EXPORT -> runCatching {
                val json = SettingsBackup.export(prefs.all)
                a.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: error("sem acesso ao arquivo")
                a.toast("Backup exportado (sem endereço da câmera, posição ou OBD)")
            }.onFailure { a.toast("Falha ao exportar: ${it.message}") }
            REQ_IMPORT -> runCatching {
                val text = a.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("sem acesso ao arquivo")
                val values = SettingsBackup.import(text)
                val ed = prefs.edit()
                for ((k, v) in values) when (v) {
                    is Boolean -> ed.putBoolean(k, v)
                    is Int -> ed.putInt(k, v)
                    is Float -> ed.putFloat(k, v)
                    is String -> ed.putString(k, v)
                }
                ed.apply()
                a.onLookChanged()
                a.toast("Configurações importadas (${values.size} itens). Reabra os Ajustes para conferir.")
            }.onFailure { a.toast("Não importou: ${it.message}") }
        }
    }

    private companion object {
        const val REQ_EXPORT = 45
        const val REQ_IMPORT = 46
    }
}
