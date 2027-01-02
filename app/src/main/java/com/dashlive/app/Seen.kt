package com.dashlive.app

/** Algo visto no vídeo: tipo, confiança e caixa em coordenadas de 0 a 1 (esquerda, topo, direita, base). */
class Seen(val kind: Kind, val score: Float, val l: Float, val t: Float, val r: Float, val b: Float) {
    /** Fração de pixels âmbar forte no canto esquerdo/direito das lanternas (para achar o pisca). */
    var ambL = 0f
    var ambR = 0f
    /** Parece vir de frente (faróis brancos predominam sobre as lanternas). Só serve à noite, ver [Oncoming]. */
    var oncoming = false
    /** Pequeno demais na imagem analisada: pode ser poste, sinal ou reflexo. Não é desenhado. Ver [BoxFilter]. */
    var small = false
}

/** [heightM] = altura real da caixa do detector (moto e bicicleta sem o piloto), usada na distância. */
enum class Kind(val heightM: Float) {
    CAR(1.5f), TRUCK(3.0f), BUS(3.0f), MOTORCYCLE(1.2f), BICYCLE(1.1f), PERSON(1.7f);

    /** Anda no trânsito como o seu carro: serve de "carro da frente". */
    val motor: Boolean get() = this != BICYCLE && this != PERSON
}
