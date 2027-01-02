package com.dashlive.app

/**
 * O mapa da Estrada: recebe a posição (GPS, viagem reproduzida ou teste), pede as ruas em volta quando
 * o carro sai da área já lida e mantém no [route] a rua, o limite e o que vem à frente.
 *
 * [load] lê as ruas em volta de um ponto (disco ou internet; devolve também se veio da internet) e roda
 * numa thread própria; [post] traz o resultado para a thread da tela. [nanos] é o relógio, na mesma base
 * dos quadros da tela (a cena 3D anda no mesmo [route]). Puro, testado em `RoadMapTest`.
 */
internal class RoadMap(
    private val load: (Double, Double) -> Pair<OsmMap, Boolean>,
    private val post: (() -> Unit) -> Unit,
    private val nanos: () -> Long,
    private val background: (() -> Unit) -> Unit = { Thread(it).start() },
) {
    val route = RouteTracker()

    /** Situação do mapa para o painel, para quando ainda não há rua encaixada. */
    var status: String? = null
        private set
    private var fetching = false
    private var triedAt = Long.MIN_VALUE
    private var reload = false

    /** Posição nova: encaixa na rua e, se precisar, pede mais mapa. */
    fun onLocation(lat: Double, lon: Double, bearingDeg: Float?) {
        route.onLocation(lat, lon, bearingDeg, nanos())
        feed(lat, lon)
    }

    /** Anda no mapa até agora com a velocidade [speedKmh] (null = desconhecida: fica onde está). */
    fun advance(speedKmh: Float?) = route.advance(nanos(), (speedKmh ?: 0f) / 3.6f)

    /**
     * Pede as ruas em volta quando a posição fica a mais de [REFETCH_M] m do centro do mapa (que tem
     * 450 m para cada lado). No máximo um pedido a cada 15 s.
     */
    fun feed(lat: Double, lon: Double) {
        if (fetching) return
        // o centro é o do MAPA, não o do pedido: um mapa guardado pode ter o centro até 225 m daqui
        val m = route.map
        if (m != null && !reload && RouteSim.distance(m.refLat, m.refLon, lat, lon) < REFETCH_M) return
        val now = nanos()
        if (triedAt != Long.MIN_VALUE && now - triedAt < RETRY_NANOS) return
        triedAt = now
        fetching = true
        if (m == null) status = "baixando o mapa…"
        background {
            val r = runCatching { load(lat, lon) }
            post {
                fetching = false
                r.onSuccess { (map, online) ->
                    reload = false
                    status = if (online) "mapa ok" else "mapa guardado"
                    route.setMap(map)
                }.onFailure { status = "mapa: ${it.message}" }
            }
        }
    }

    /** Os mapas offline mudaram: pede a rua de novo na próxima posição. */
    fun reload() {
        reload = true
        triedAt = Long.MIN_VALUE
    }

    companion object {
        const val REFETCH_M = 250.0
        private const val RETRY_NANOS = 15_000_000_000L
    }
}
