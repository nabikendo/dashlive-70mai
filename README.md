# DashLive 70mai

O DashLive exibe o vídeo ao vivo da câmera **70mai A200 (DR2210)** em celulares e tablets Android. Ele abre na **Estrada**: a cena 3D ao redor do carro em tela cheia, com os veículos detectados e a rua real do mapa. O vídeo grande fica a um toque, no botão **Vídeo** da barra de baixo. Um adaptador OBD2 Bluetooth é opcional para consultar dados do carro.

**[Baixar o APK estável](https://github.com/nabikendo/dashlive-70mai/releases/latest)** · [Novidades da v1.15.0](RELEASE_NOTES.md)

## Instalação e primeira conexão

1. Em um aparelho ARM com Android 8.0 ou superior, abra a release estável e baixe o arquivo `DashLive-v1.15.0.apk` em **Assets**. Abra o APK e confirme a instalação no Android.
2. Ligue a A200 e abra o DashLive. Toque em **Procurando a câmera** e digite a senha do Wi-Fi dela. No Android 13 ou mais novo, depois disso o app entra sozinho sempre que a câmera liga; do 10 ao 12, o sistema pergunta a cada vez. Conectar pelas configurações do Android também funciona. Feche o aplicativo da 70mai caso ele esteja usando a transmissão.
3. Use **Câmeras** para alternar entre a frontal e a traseira, se instalada. A A200 transmite uma lente por vez.
4. O app abre na **Estrada** (dá para desligar em **Ajustes → Tela → Abrir na Estrada**). Toque em **Vídeo** para ver a imagem grande da câmera e em **Estrada** para voltar à cena. Se o vídeo não carregar, toque em **Reconectar**. A opção **Ajustes → Forçar RTSP por TCP** também está disponível.

Para atualizar uma instalação da versão estável ou da prévia anterior, conecte o aparelho à internet e use **Ajustes → Outros → Verificar atualização**. O Android instala a atualização sobre o DashLive e preserva os ajustes. O aplicativo **DashLive teste** usa um pacote separado.

## Recursos

| Recurso | Como funciona |
| --- | --- |
| Vídeo ao vivo | A A200 envia a imagem por RTSP pela rede Wi-Fi local, em tela cheia a um toque. Há controles de reconexão, troca de lente e tela cheia. |
| Estrada (tela principal) | Cena 3D ao redor do carro em tela cheia, com poucos botões grandes. O detector identifica veículos e pessoas no próprio aparelho e só desenha o que realmente detectou — sem detecção, a cena fica limpa. A cena acompanha as ruas do OpenStreetMap quando há dados disponíveis, e as detecções também podem aparecer sobre o vídeo. |
| Mapas offline | Em **Ajustes → Mapas offline**, escolha a região pela localização ou por um link do OpenStreetMap. O download pode ser retomado, e a Estrada consulta os dados salvos antes de buscar ruas na internet. Ao atualizar, o mapa antigo vale até o novo chegar inteiro. |
| Avisos da rua | Radar, curva, lombada, limite de velocidade (do OpenStreetMap), placa de PARE e "O carro da frente andou" numa faixa grande no alto da Estrada, com bipe ou com voz. Em **Ajustes → Avisos na Estrada**. |
| Foto e últimos 30 s | Os botões **Foto** e **Salvar 30 s** guardam a imagem ao vivo (640×360) no álbum DashLive da galeria. A gravação completa continua no cartão da câmera. |
| Janela flutuante | O botão **Janela** deixa a câmera pequena por cima do Waze, do Maps ou de outro app. |
| Viagens | Com a Estrada aberta, a viagem é gravada no aparelho. Segure o botão **Estrada** para ver os números, reproduzir no mapa, exportar em GPX ou apagar. |
| Cartões de vidro | Estado da câmera, OBD2 e atualização flutuam em cartões de vidro sobre a cena/vídeo (desligável em **Ajustes → Tela**; no modo economia voltam ao grafite). Com um adaptador ELM327 Bluetooth pareado, o cartão do carro mostra velocidade, rotação e outros dados fornecidos pelo veículo. Motor quente, bateria fraca e tanque baixo viram aviso. A leitura de setas e faróis é específica do Ford Ka testado. |
| Controles no celular | A barra de baixo reúne **Estrada/Vídeo**, **Câmeras**, **Foto**, **Salvar 30 s**, **Reconectar**, **Tela cheia** e **Ajustes** (só ícones no celular). A janela flutuante fica em **Câmeras**. OBD2, diagnóstico, atualização e Android Auto ficam em **Ajustes → Outros**. |

## Alertas experimentais

Em **Ajustes → Assistência ao motorista**, você pode ativar o aviso de colisão frontal (FCW) e o aviso de saída de faixa (LDW). A assistência começa desligada. O FCW estima a distância e o tempo até bater pela imagem da câmera frontal, já descontando o atraso de ~1 s da transmissão, e avisa também quando você fica colado no carro da frente. Num "FREIE!", o app salva o vídeo na galeria. O LDW usa as marcações da pista e, quando o OBD fornece a seta, suprime o aviso para o lado sinalizado.

O teste no Galaxy Tab S9 FE cobre a demonstração de saída de faixa e a leitura de mapas offline. O aviso de colisão foi medido com vídeos públicos de trânsito de outra câmera; a precisão com a A200 e a audibilidade dos bipes no carro ainda aguardam validação. O atraso da câmera limita o aviso em velocidade alta, e ele ainda é fraco para pedestres acima de 30 km/h e em curvas fechadas. O teste físico no Galaxy S24 FE também está pendente.

## Privacidade e permissões

Sem conta e sem servidor próprio. O vídeo vem da câmera pela rede local. Para desenhar a rua real, a posição do GPS vai aos servidores do OpenStreetMap (Overpass); com mapas offline, a Estrada usa o mapa guardado. As viagens, a última posição e a senha do Wi-Fi da câmera ficam só no aparelho, fora do backup do Google. Fotos e vídeos salvos vão para a galeria. Permissões: câmera (só o teste com a câmera do celular), localização (velocidade, mapa e viagens), Bluetooth (adaptador OBD2 pareado), rede/internet (Wi-Fi da câmera, mapa e atualização) e instalar pacotes (atualização dentro do app). A trava com biometria é opcional e desligada por padrão; a biometria é conferida pelo Android.

## Compilar e testar

Use JDK 17 (ou mais novo), Gradle 9.9.4 e Android SDK 37.1 (AGP 9.5.3, Kotlin 2.5). Antes de compilar, baixe o modelo EfficientDet-Lite0 indicado no passo **Baixar modelo de detecção** do [fluxo de build](.github/workflows/build.yml) e salve-o em `app/src/main/assets/efficientdet_lite0.tflite`.

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

O APK de desenvolvimento fica em `app/build/outputs/apk/debug/app-debug.apk`. Os testes abrem as telas do app sem aparelho (Robolectric) e guardam as imagens em `app/build/telas`; só a cena 3D não abre neles.

O GitHub Actions executa os testes, o lint e a compilação em cada PR ([testes.yml](.github/workflows/testes.yml)). Na main e nas tags, compila o APK de distribuição e usa a chave de release para assiná-lo ([build.yml](.github/workflows/build.yml)).

[Licença MIT](LICENSE)
