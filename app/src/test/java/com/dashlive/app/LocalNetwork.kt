package com.dashlive.app

import android.net.Network
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNetwork
import java.net.URL
import java.net.URLConnection

/**
 * No simulador, "pela rede da câmera" é pela rede deste computador. O caminho do Android usa um método que só o Java
 * dele tem: a thread do app morria com NoSuchMethodError. Vale para todos os testes (`robolectric.properties`).
 */
@Implements(Network::class)
class LocalNetwork : ShadowNetwork() {
    @Implementation
    fun openConnection(url: URL): URLConnection = url.openConnection()
}
