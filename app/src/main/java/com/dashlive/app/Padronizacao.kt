package com.dashlive.app

import org.json.JSONObject
import java.text.Normalizer

/**
 * Padronização (mesma rodada dos outros apps): lógica pura, testável no PC.
 * Sem Android aqui — a tela fica em SettingsDialog, InfoDialogs e ScreenLook.
 */

/** Taxa de atualização da tela: só modos que o aparelho reporta; economia limita a 60 Hz. */
object DisplayRates {
    /** Taxas distintas (Hz, arredondadas) que o aparelho oferece, em ordem crescente. */
    fun offered(rates: List<Float>): List<Int> =
        rates.map { kotlin.math.round(it).toInt() }.filter { it > 0 }.distinct().sorted()

    /**
     * Taxa efetiva: [wanted] 0 = a maior oferecida; senão a maior oferecida até [wanted]
     * (nunca promete 90/120 num aparelho que não reporta). Economia limita a 60.
     * Devolve null quando o aparelho só oferece uma taxa (nada a escolher).
     */
    fun effective(offered: List<Int>, wanted: Int, economy: Boolean): Int? {
        if (offered.size < 2) return null
        val cap = if (economy) minOf(wanted.takeIf { it > 0 } ?: 60, 60) else wanted
        return if (cap <= 0) offered.max() else offered.filter { it <= cap }.maxOrNull() ?: offered.min()
    }
}

/**
 * Backup das configurações (JSON). Lista fechada de chaves seguras: endereço da câmera,
 * URL personalizada, adaptador OBD (MAC) e última posição NUNCA entram — por construção,
 * não por filtro depois. Importar ignora qualquer chave fora da lista.
 */
object SettingsBackup {
    const val FORMAT = "dashlive-ajustes"
    const val VERSION = 1

    // chave -> tipo ("b" boolean, "i" int, "f" float, "s" string)
    val KEYS: Map<String, String> = linkedMapOf(
        // câmera / vídeo (sem ip/custom: podem identificar a rede ou guardar credencial)
        "native" to "b", "tcp" to "b", "rearLens" to "b", "mainPath" to "s", "rearPath" to "s",
        "autoRear" to "b", "autoRearHold" to "i", "altLens" to "b", "altSeconds" to "i",
        "phoneCamTest" to "b",
        // estrada
        "roadStyle" to "s", "roadDay" to "s", "nightDim" to "b", "autoRoad" to "b", "startRoad" to "b",
        // ADAS
        "adas_enabled" to "b", "adas_fcw_enabled" to "b", "adas_ldw_enabled" to "b",
        "adas_sensitivity" to "s", "adas_volume" to "i", "adas_frame_skip" to "i",
        "adas_calibration_f_px" to "f", "adas_calibration_x_offset" to "f", "adas_clip" to "b",
        // avisos na Estrada
        "alert_speed_radar" to "b", "alert_lead_moved" to "b", "alert_car" to "b", "alert_voice" to "b",
        // padronização
        "refreshRate" to "i", "economyMode" to "b", "dynamicTheme" to "b", "liquidGlass" to "b",
        "screenPrivacy" to "b", "vibrateButtons" to "b", "biometricLock" to "b",
        "autoUpdateCheck" to "b", "language" to "s", "pipOnLeave" to "b",
    )

    /** Chaves que jamais entram no backup (documentado; a lista acima já as exclui). */
    val NEVER = setOf("ip", "custom", "obdAddr", "obdName", "lastLat", "lastLon")

    fun export(values: Map<String, Any?>): String {
        val prefs = JSONObject()
        for ((key, type) in KEYS) {
            val v = values[key] ?: continue
            val ok = when (type) {
                "b" -> v is Boolean
                "i" -> v is Int
                "f" -> v is Float
                else -> v is String
            }
            if (ok) prefs.put(key, v)
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("prefs", prefs)
            .toString(2)
    }

    /** Lê um backup; devolve só chaves da lista, com o tipo certo. Erro = exceção com motivo. */
    fun import(text: String): Map<String, Any> {
        val root = runCatching { JSONObject(text) }
            .getOrElse { throw IllegalArgumentException("arquivo não é um backup do DashLive (JSON inválido)") }
        if (root.optString("format") != FORMAT) {
            throw IllegalArgumentException("arquivo não é um backup do DashLive")
        }
        if (root.optInt("version", -1) > VERSION) {
            throw IllegalArgumentException("backup de uma versão mais nova do DashLive")
        }
        val prefs = root.optJSONObject("prefs")
            ?: throw IllegalArgumentException("backup sem configurações")
        val out = LinkedHashMap<String, Any>()
        for ((key, type) in KEYS) {
            if (!prefs.has(key) || prefs.isNull(key)) continue
            val v: Any? = when (type) {
                "b" -> if (prefs.opt(key) is Boolean) prefs.getBoolean(key) else null
                "i" -> if (prefs.opt(key) is Number) prefs.getInt(key) else null
                "f" -> if (prefs.opt(key) is Number) prefs.getDouble(key).toFloat() else null
                else -> prefs.opt(key) as? String
            }
            if (v != null) out[key] = v
        }
        if (out.isEmpty()) throw IllegalArgumentException("backup sem nenhuma configuração conhecida")
        return out
    }
}

/** Busca nos ajustes/funções: título + palavras-chave, sem acento e sem caixa. */
object SettingsSearch {
    data class Entry(val id: String, val title: String, val keywords: String)

    val ENTRIES = listOf(
        Entry("cameras", "Câmeras (frontal/traseira)", "lente frontal traseira alternar celular"),
        Entry("wifi", "Wi-Fi da câmera", "senha rede conectar entrar sozinho automatico 70mai"),
        Entry("estrada", "Estrada", "3d cena tesla ao redor do carro deteccao veiculos mapa rua abrir inicio"),
        Entry("viagens", "Viagens gravadas", "replay reproduzir historico csv gpx exportar compartilhar apagar distancia"),
        Entry("adas", "Assistência ao motorista (FCW/LDW)", "colisao faixa aviso bipe sensibilidade volume som frear salvar video"),
        Entry("avisos", "Avisos na Estrada: bipes e voz", "radar limite velocidade curva lombada voz falar bipe som volume silencio carro da frente andou semaforo motor quente temperatura bateria tanque combustivel"),
        Entry("re", "Câmera de ré pela seta", "re seta obd tempo"),
        Entry("mapas", "Mapas offline", "osm openstreetmap baixar cidade rua"),
        Entry("obd", "Carro (OBD2)", "elm327 bluetooth velocidade rpm adaptador"),
        Entry("diagnostico", "Diagnóstico da câmera", "teste rtsp portas relatorio compartilhar"),
        Entry("atualizar", "Verificar atualização", "versao nova baixar instalar github"),
        Entry("janela", "Janela flutuante (por cima do Waze ou Maps)", "pip picture flutuar pequena outro app sair"),
        Entry("tela", "Tela: 90/120 FPS, economia, tema, vidro", "fps hz taxa atualizacao brilho economia bateria tema dinamico cor vidro glass liquidglass"),
        Entry("privacidade-tela", "Privacidade na tela", "flag secure captura gravacao tela"),
        Entry("biometria", "Trava com biometria", "digital rosto senha bloqueio seguranca"),
        Entry("backup", "Backup das configurações", "exportar importar json restaurar"),
        Entry("idioma", "Idioma", "portugues english lingua"),
        Entry("permissoes", "Permissões explicadas", "camera localizacao bluetooth gps porque"),
        Entry("privacidade", "Privacidade", "dados posicao overpass servidor conta"),
        Entry("agradecimentos", "Agradecimentos", "creditos licencas kenney osm filament liquidglass"),
        Entry("novidades", "Novidades desta versão", "whats new mudancas versao"),
        Entry("feedback", "Enviar feedback", "erro problema sugestao issue github"),
        Entry("compartilhar", "Compartilhar o app", "indicar enviar amigo"),
        Entry("sobre", "Sobre o DashLive", "versao motor endereco licenca"),
        Entry("android-auto", "Android Auto", "open headunit tablet"),
        Entry("introducao", "Rever a introdução", "onboarding primeiros passos ajuda"),
    )

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")

    fun filter(query: String): List<Entry> {
        val q = normalize(query).trim()
        if (q.isEmpty()) return ENTRIES
        val terms = q.split(Regex("\\s+"))
        return ENTRIES.filter { e ->
            val hay = normalize(e.title + " " + e.keywords)
            terms.all { it in hay }
        }
    }
}

/** Textos da padronização (pt-BR; o inglês cobre a seção nova — ver Ajustes → Idioma). */
object StandardTexts {
    const val WHATS_NEW_TITLE = "Novidades do DashLive"
    val WHATS_NEW = """
        • Aviso de colisão que enxerga de dia e desconta o atraso da câmera. Continua experimental: é uma ajuda, não um sistema de segurança.
        • Distância do carro da frente em segundos, e avisos grandes de radar, curva, lombada e limite. Em Ajustes → Avisos na Estrada, o app pode falar em vez de bipar.
        • Foto e "Salvar 30 s": guardam o momento na galeria, no álbum DashLive. Num "FREIE!", o vídeo é salvo sozinho.
        • Wi-Fi da câmera: toque em "Procurando a câmera" e digite a senha uma vez; depois o app entra sozinho quando ela liga (Android 13 ou mais novo).
        • Janela flutuante: a câmera pequena por cima do Waze ou do Maps (botão Janela, ou em Câmeras).
        • Avisos do carro pelo OBD2: motor quente, bateria fraca e tanque baixo.
        • Viagens: números de cada uma, arquivo GPX para compartilhar e apagar. Ficam fora do backup do Google.
        • Mapas offline: atualizar não apaga mais o mapa que você tem.
    """.trimIndent()

    const val PRIVACY_TITLE = "Privacidade"
    val PRIVACY = """
        O DashLive não tem conta nem servidor próprio e não envia seus dados para o desenvolvedor.

        • Vídeo: vem da sua câmera 70mai pela rede Wi-Fi local. Não sai do aparelho.
        • Fotos e vídeos salvos: ficam na galeria, no álbum DashLive. Se a galeria faz backup na nuvem (como o Google Fotos), eles vão junto.
        • Wi-Fi da câmera: o nome e a senha que o app usa para entrar nela ficam só no aparelho, fora do backup do Google e do backup das configurações.
        • Posição: para desenhar a rua real na Estrada, a posição do GPS é enviada aos servidores do OpenStreetMap (Overpass), junto com o pedido das ruas em volta. Com mapas offline baixados, a Estrada usa o mapa guardado e não precisa dessa consulta. Para baixar a cidade onde você está, a posição vai uma vez à busca do OpenStreetMap (Nominatim).
        • Viagens: com a Estrada aberta, a viagem é gravada em CSV só no aparelho (pasta do app). Nada é enviado, nem para o backup do Google. Um arquivo GPX só sai se você compartilhar ou salvar.
        • Diagnóstico e feedback: só saem do aparelho se você tocar em compartilhar/enviar, e vão para onde você escolher.
        • Atualização: consulta as Releases do GitHub (github.com/nabikendo/dashlive-70mai) quando há internet.
        • Backup das configurações: o JSON exportado não leva endereço da câmera, URL personalizada, adaptador OBD nem posição.
        • Backup do Google: se estiver ligado no aparelho, leva só os ajustes do DashLive. Viagens, última posição, mapas e diagnóstico ficam de fora. Ao trocar de aparelho por cabo ou Wi-Fi, vai tudo.
        • Permissões: veja Ajustes → Permissões explicadas, com o porquê de cada uma.
    """.trimIndent()

    const val CREDITS_TITLE = "Agradecimentos"
    val CREDITS = """
        • Carros 3D: Kenney Car Kit (CC0), kenney.nl.
        • Ruas e mapa: © colaboradores do OpenStreetMap (ODbL), via Overpass e Nominatim.
        • Detecção de veículos: EfficientDet-Lite0 (Apache 2.0), TensorFlow Lite Task Library.
        • Estrada 3D: Filament, do Google (Apache 2.0).
        • Vidro dos cartões: LiquidGlass (Apache 2.0), com Jetpack Compose (Apache 2.0).
        • Vídeo reserva: Media3/ExoPlayer (Apache 2.0).
        • Android Auto no tablet: Open Headunit, app separado (AGPL) — o DashLive só o abre, não o inclui.
        • DashLive: licença MIT. Código em github.com/nabikendo/dashlive-70mai.
    """.trimIndent()

    /** (permissão, para quê) — nomes do manifesto, em português claro. */
    val PERMISSIONS = listOf(
        "Câmera" to "Só para o teste \"Celular: câmera traseira\" em Câmeras. A imagem da 70mai vem pelo Wi-Fi e não usa esta permissão.",
        "Localização (GPS)" to "Velocidade na Estrada, dia/noite automático, rua real do mapa e gravação das viagens. A posição vai ao OpenStreetMap quando a Estrada busca a rua (veja Privacidade).",
        "Bluetooth" to "Falar com o adaptador OBD2 (ELM327) já pareado: velocidade, RPM, setas e faróis. O app não procura aparelhos novos.",
        "Wi-Fi / rede" to "Entrar no Wi-Fi da câmera e reconhecer que aquela rede é a câmera (e não a de casa).",
        "Internet" to "Mapa da Estrada, mapas offline e atualização pelo GitHub — sempre por uma rede com internet, nunca pelo Wi-Fi da câmera.",
        "Instalar pacotes" to "Instalar a atualização baixada de dentro do próprio app (Ajustes → Verificar atualização).",
        "Biometria" to "Só se você ligar a trava em Ajustes. A digital/rosto é conferida pelo Android; o DashLive não vê nem guarda biometria.",
    )

    val ONBOARDING = listOf(
        "Bem-vindo ao DashLive" to
            "Ele mostra o vídeo ao vivo da câmera 70mai A200 neste aparelho.\n\n" +
            "1. Ligue a câmera.\n2. Toque em \"Procurando a câmera\" e digite a senha do Wi-Fi dela: depois o app entra sozinho.\n" +
            "3. Feche o app oficial da 70mai se ele estiver usando o vídeo — a câmera manda um vídeo por vez.",
        "Câmeras e Estrada" to
            "Em Câmeras você troca entre a lente frontal e a traseira (uma por vez) ou alterna entre elas.\n\n" +
            "A Estrada desenha os veículos à frente em cena 3D ou sobre o vídeo, com a rua real do OpenStreetMap. " +
            "Segure o botão Estrada para reproduzir uma viagem gravada.",
        "Ajustes e privacidade" to
            "Nos Ajustes ficam a assistência ao motorista (experimental, desligada por padrão), mapas offline, " +
            "OBD2, diagnóstico e atualização.\n\n" +
            "Sem conta e sem servidor próprio: a posição só vai ao OpenStreetMap quando a Estrada busca a rua. " +
            "Detalhes em Ajustes → Privacidade.",
    )
}
