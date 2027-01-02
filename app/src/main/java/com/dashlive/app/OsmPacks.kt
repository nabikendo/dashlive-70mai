package com.dashlive.app

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mapas offline guardados no aparelho (botão "Baixar mapa" nos Ajustes). Pensado para o tablet só
 * Wi-Fi: no carro ele fica no Wi-Fi da câmera, sem internet; o mapa baixado em casa cobre a cidade.
 *
 * - A região vem do Nominatim (busca do OpenStreetMap): link/número da relação, ou a cidade onde
 *   o aparelho está (posição do GPS → nome e limites do município).
 * - As ruas vêm do Overpass em pedaços de [STEP]° (~5 km), limitados a [RADIUS_M] em volta do centro
 *   (municípios grandes: o resto é zona rural). Cada pedaço baixado fica guardado: se o servidor cair
 *   no meio, "Continuar" retoma de onde parou ([PackStore]).
 * - Ficam em `filesDir/osm_pack` (não somem com "limpar cache"). A posição/região vai para o
 *   Nominatim e o Overpass (servidores públicos do OpenStreetMap).
 */
object OsmPacks {
    const val STEP = 0.05
    const val RADIUS_M = 12_000.0
    private const val UA = "DashLive-app"

    /** Região a baixar: [id] = "R<relação>" do OSM. */
    class Region(val id: String, val name: String, val lat: Double, val lon: Double,
                 val s: Double, val w: Double, val n: Double, val e: Double)

    @Volatile private var loaded: OsmPack? = null
    @Volatile private var infos: List<OsmPack.Info>? = null

    private fun store(ctx: Context) = PackStore(File(ctx.filesDir, "osm_pack").apply { mkdirs() })

    /** Número da relação a partir de um link do openstreetmap.org, "R336809" ou só o número. */
    fun relationId(text: String): Long? {
        val t = text.trim()
        Regex("relation/(\\d+)").find(t)?.let { return it.groupValues[1].toLongOrNull() }
        Regex("^[Rr]?(\\d+)$").find(t)?.let { return it.groupValues[1].toLongOrNull() }
        return null
    }

    private fun get(cm: ConnectivityManager, url: String): String {
        val net = Updater.internetNetwork(cm) ?: throw Updater.NoInternet()
        val c = net.openConnection(URL(url)) as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "pt-BR")
        if (c.responseCode != 200) throw IOException("busca do mapa respondeu ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun regionFrom(o: org.json.JSONObject): Region {
        val bb = o.getJSONArray("boundingbox") // s, n, w, e (texto)
        val type = o.optString("osm_type")
        val id = (if (type == "relation") "R" else type.take(1).uppercase()) + o.getLong("osm_id")
        val addr = o.optJSONObject("address")
        val name = addr?.let { a ->
            listOf("city", "town", "municipality", "village").firstNotNullOfOrNull { a.optString(it).ifBlank { null } }
        } ?: o.optString("name").ifBlank { o.optString("display_name").substringBefore(',') }
        return Region(id, name, o.getDouble("lat"), o.getDouble("lon"),
            bb.getString(0).toDouble(), bb.getString(2).toDouble(), bb.getString(1).toDouble(), bb.getString(3).toDouble())
    }

    /** Região de uma relação do OSM (ex.: município). */
    fun lookupRelation(cm: ConnectivityManager, rel: Long): Region {
        val arr = JSONArray(get(cm, "https://nominatim.openstreetmap.org/lookup?osm_ids=R$rel&format=json&addressdetails=1"))
        if (arr.length() == 0) throw IOException("região R$rel não encontrada")
        return regionFrom(arr.getJSONObject(0))
    }

    /** Município onde fica (lat, lon). */
    fun cityAt(cm: ConnectivityManager, lat: Double, lon: Double): Region {
        val u = "https://nominatim.openstreetmap.org/reverse?lat=%.5f&lon=%.5f&zoom=10&format=json&addressdetails=1"
            .format(java.util.Locale.US, lat, lon)
        val o = org.json.JSONObject(get(cm, u))
        if (o.has("error")) throw IOException("cidade não encontrada aqui")
        return regionFrom(o)
    }

    fun list(ctx: Context): List<OsmPack.Info> = infos ?: store(ctx).list().also { infos = it }

    /** O download desta região que parou no meio (a primeira vez, ou uma atualização). */
    internal fun half(ctx: Context, id: String): OsmPack.Info? = store(ctx).half(id)

    fun delete(ctx: Context, id: String) { store(ctx).delete(id); forget(id) }

    private fun forget(id: String) {
        if (loaded?.info?.id == id) loaded = null
        infos = null
    }

    /** Pacote que cobre (lat, lon), já lido (fica na memória até trocar de região). */
    fun find(ctx: Context, lat: Double, lon: Double): OsmPack? {
        loaded?.let { if (it.info.covers(lat, lon)) return it }
        val info = list(ctx).firstOrNull { it.covers(lat, lon) } ?: return null
        val t0 = System.currentTimeMillis()
        val p = store(ctx).read(info) ?: return null
        Log.i("DashLive", "pacote ${info.name}: ${p.wayCount} ruas lidas em ${System.currentTimeMillis() - t0} ms")
        loaded = p
        return p
    }

    /** Baixa (ou continua) [plan] dos servidores do OpenStreetMap; o resto é com o [PackStore.download]. */
    fun download(
        ctx: Context, cm: ConnectivityManager, plan: OsmPack.Info,
        cancel: AtomicBoolean, progress: (Int, Int, String) -> Unit,
    ): OsmPack.Info {
        val net = Updater.internetNetwork(cm) ?: throw Updater.NoInternet()
        try {
            return store(ctx).download(
                plan, fetch = { (s, w, n, e) -> OsmClient.overpass(net, OsmMap.queryBox(s, w, n, e), 120_000, tries = 3) },
                cancel = cancel::get, progress = progress,
            )
        } finally {
            forget(plan.id)
        }
    }
}
