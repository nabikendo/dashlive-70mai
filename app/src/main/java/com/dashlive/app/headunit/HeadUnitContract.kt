/*
 * Adaptado do Open Headunit (https://github.com/andreknieriem/open-headunit), de Andre Rinas (andreknieriem) e
 * colaboradores, licença GNU AGPL v3: contract/src/main/java/com/andrerinas/openheadunit/contract/
 * HeadUnitIntent.kt, versão 4.2.2 (commit dedd4b1, 25/12/2026).
 *
 * Mudanças no DashLive (26/12/2026): só as constantes que o DashLive usa, com comentários em
 * português; as classes de Intent não foram copiadas. Ver CREDITOS.md.
 */
package com.dashlive.app.headunit

/**
 * Nomes que o Open Headunit usa para falar com outros apps do mesmo aparelho. Atenção: o PACOTE é
 * `com.andrerinas.headunitrevived`, mas os COMANDOS começam com `com.andrerinas.openheadunit`
 * (o app mudou de nome e manteve o pacote da loja). Trocar um pelo outro não dá erro, só não funciona.
 */
object HeadUnitContract {
    const val PACKAGE = "com.andrerinas.headunitrevived"
    private const val PREFIX = "com.andrerinas.openheadunit"

    /** Tela do Android Auto (exportada; sem sessão ela mesma volta para a tela inicial dele). */
    const val PROJECTION_ACTIVITY = "$PREFIX.aap.AapProjectionActivity"
    /** Recebe os comandos abaixo (`automation/AutomationReceiver`, aberto a qualquer app). */
    const val COMMAND_RECEIVER = "$PREFIX.automation.AutomationReceiver"

    /** Sem extras: procura um celular no cabo USB e conecta. */
    const val ACTION_CONNECT = "$PREFIX.ACTION_CONNECT"
    /** [EXTRA_STATE] = `day`, `night` ou `auto`. GRAVA a escolha nos ajustes do Open Headunit. */
    const val ACTION_SET_NIGHT_MODE = "$PREFIX.ACTION_SET_NIGHT_MODE"
    /** Resposta em JSON no resultado do broadcast ordenado: connected, versionName, flavor, state. */
    const val ACTION_QUERY_STATE = "$PREFIX.ACTION_QUERY_STATE"
    const val EXTRA_STATE = "state"

    /** Enviado a cada mudança da sessão do Android Auto; [EXTRA_STATE] diz qual. */
    const val SESSION_STATE = "$PACKAGE.SESSION_STATE"
    const val STATE_CONNECTING = "connecting"
    const val STATE_CONNECTED = "connected"
    const val STATE_PROJECTING = "projecting"

    /**
     * Próxima manobra, enviada só aos apps que a pessoa marcou em Ajustes → Navegação → "Share
     * navigation with apps" (versão do GitHub, a partir da 4.1.0; a da Play Store não envia).
     */
    const val NAVIGATION_UPDATE = "$PACKAGE.NAVIGATION_UPDATE"
    /** Metros até a manobra, ou -1. */
    const val EXTRA_DISTANCE_METERS = "distance_meters"
    /** Rua depois da manobra, ou vazio. */
    const val EXTRA_ROAD = "road"
    /** Rua onde o carro está, ou vazio. */
    const val EXTRA_CURRENT_ROAD = "current_road"
    /** Tipo da manobra (0 a 19, ver [NavStep.Kind]). */
    const val EXTRA_NEXT_EVENT_TYPE = "next_event_type"
    /** Texto da manobra no idioma do Open Headunit. */
    const val EXTRA_ACTION_TEXT = "action_text"
    /** 1 = esquerda, 2 = direita, 3 = não informado. */
    const val EXTRA_TURN_SIDE = "turn_side"
    /** Número da saída da rotatória; 0 ou -1 = não informado. */
    const val EXTRA_TURN_NUMBER = "turn_number"
    /** Metros até o destino, ou -1. */
    const val EXTRA_TOTAL_DISTANCE_METERS = "total_distance_meters"
    /** Hora de chegada, como o app de navegação escreve, ou vazio. */
    const val EXTRA_ESTIMATED_ARRIVAL = "estimated_arrival"
}
