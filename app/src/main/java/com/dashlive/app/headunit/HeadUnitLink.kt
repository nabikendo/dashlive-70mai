package com.dashlive.app.headunit

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.dashlive.app.headunit.HeadUnitContract as Ohu
import org.json.JSONObject

/**
 * Conversa com o Open Headunit instalado no mesmo aparelho, só por mensagens (broadcasts):
 * recebe a próxima manobra ([onNav]) e se o Android Auto está conectado ([onSession]), e manda os
 * comandos de conectar e de dia/noite. Tudo na thread principal.
 *
 * As mensagens são abertas: outro app poderia mandar uma falsa. Por isso elas só mudam o que aparece
 * na tela (nunca som, câmera ou ajustes) e os textos são limitados ([NavStep.of]).
 */
class HeadUnitLink(
    private val ctx: Context,
    private val onNav: (NavStep?) -> Unit,
    private val onSession: (Session) -> Unit,
) {
    enum class Session { OFF, CONNECTING, ON }

    /** O que o Open Headunit respondeu sobre si mesmo; null = ainda não respondeu. */
    class Info(val version: String, val flavor: String) {
        /** Só a versão do GitHub, a partir da 4.1, manda a navegação para outros apps. */
        val sharesNavigation: Boolean
            get() {
                val (major, minor) = version.split('.', '-').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)
                return flavor == "github" && (major > 4 || major == 4 && minor >= 1)
            }
    }

    var session = Session.OFF
        private set
    var info: Info? = null
        private set
    private var registered = false

    val installed: Boolean get() = ctx.packageManager.getLaunchIntentForPackage(Ohu.PACKAGE) != null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // extras de outro app podem vir com o tipo errado ou corrompidos: ignora a mensagem
            runCatching {
                when (i.action) {
                    Ohu.NAVIGATION_UPDATE -> onNav(readNav(i))
                    Ohu.SESSION_STATE -> setSession(
                        when (i.getStringExtra(Ohu.EXTRA_STATE)) {
                            Ohu.STATE_CONNECTING -> Session.CONNECTING
                            Ohu.STATE_CONNECTED, Ohu.STATE_PROJECTING -> Session.ON
                            else -> Session.OFF
                        }
                    )
                }
            }.onFailure { Log.w(TAG, "mensagem do Open Headunit ignorada: ${it.message}") }
        }
    }

    fun register() {
        if (registered) return
        val f = IntentFilter(Ohu.NAVIGATION_UPDATE).apply { addAction(Ohu.SESSION_STATE) }
        // exportado: quem manda é outro app
        ContextCompat.registerReceiver(ctx, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        registered = true
    }

    fun unregister() {
        if (registered) runCatching { ctx.unregisterReceiver(receiver) }
        registered = false
    }

    /** Pergunta se já está conectado (o aviso de sessão só vem quando muda). */
    fun refresh() {
        if (!installed) { info = null; setSession(Session.OFF); return }
        val reply = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val json = runCatching { JSONObject(resultData ?: return) }.getOrNull() ?: return
                info = Info(json.optString("versionName"), json.optString("flavor"))
                if (json.has("connected")) {
                    if (json.optBoolean("connected")) setSession(Session.ON)
                    else if (session == Session.ON) setSession(Session.OFF)
                }
            }
        }
        runCatching { ctx.sendOrderedBroadcast(command(Ohu.ACTION_QUERY_STATE), null, reply, null, 0, null, null) }
            .onFailure { Log.w(TAG, "Open Headunit não respondeu: ${it.message}") }
    }

    /** Procura um celular no cabo USB e conecta. */
    fun connect() = send(command(Ohu.ACTION_CONNECT))

    /** [mode] = `day`, `night` ou `auto` (ver [NightSync]). */
    fun setNightMode(mode: String) = send(command(Ohu.ACTION_SET_NIGHT_MODE).putExtra(Ohu.EXTRA_STATE, mode))

    /** Abre a tela do Android Auto se estiver conectado; senão, a tela inicial do Open Headunit. */
    fun open(): Boolean {
        if (session == Session.ON) {
            val projection = Intent().setClassName(Ohu.PACKAGE, Ohu.PROJECTION_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(projection) }.isSuccess) return true
        }
        val home = ctx.packageManager.getLaunchIntentForPackage(Ohu.PACKAGE) ?: return false
        return runCatching { ctx.startActivity(home) }.isSuccess
    }

    private fun setSession(s: Session) {
        if (s == session) return
        session = s
        Log.i(TAG, "Android Auto: $s")
        onSession(s)
    }

    private fun readNav(i: Intent) = NavStep.of(
        type = i.getIntExtra(Ohu.EXTRA_NEXT_EVENT_TYPE, 0),
        side = i.getIntExtra(Ohu.EXTRA_TURN_SIDE, 3),
        distanceM = i.getIntExtra(Ohu.EXTRA_DISTANCE_METERS, -1),
        road = i.getStringExtra(Ohu.EXTRA_ROAD),
        currentRoad = i.getStringExtra(Ohu.EXTRA_CURRENT_ROAD),
        actionText = i.getStringExtra(Ohu.EXTRA_ACTION_TEXT),
        exit = i.getIntExtra(Ohu.EXTRA_TURN_NUMBER, -1),
        totalM = i.getIntExtra(Ohu.EXTRA_TOTAL_DISTANCE_METERS, -1),
        eta = i.getStringExtra(Ohu.EXTRA_ESTIMATED_ARRIVAL),
        atMs = SystemClock.elapsedRealtime(),
    )

    private fun command(action: String) =
        Intent(action).setComponent(ComponentName(Ohu.PACKAGE, Ohu.COMMAND_RECEIVER))

    private fun send(i: Intent) {
        runCatching { ctx.sendBroadcast(i) }
            .onFailure { Log.w(TAG, "comando não enviado ao Open Headunit: ${it.message}") }
    }

    companion object {
        private const val TAG = "DashLive"
    }
}
