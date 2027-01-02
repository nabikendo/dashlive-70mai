## DashLive 1.15.0

Aviso de colisão que enxerga de dia, Wi-Fi da câmera sem passar pelas configurações, vídeo dos últimos 30 s e avisos fáceis de ler dirigindo.

- **Aviso de colisão.** De dia, ele deixava de ver a maioria dos carros à frente. Agora vê bem mais longe, e conta o tempo até bater já descontando o atraso de ~1 s da câmera. Também avisa quando você fica colado no carro da frente.
- **Distância em segundos.** O cartão da Estrada mostra o carro da frente em segundos e em metros. A Estrada e o aviso usam o mesmo número.
- **Avisos grandes.** Radar, curva, lombada, limite, placa de PARE e "O carro da frente andou" aparecem numa faixa no alto. O som do limite e do radar tem botão próprio para desligar.
- **Avisos por voz (opcional).** Em Ajustes → Avisos na Estrada, o app fala "Radar em 300 metros, limite 60" em vez de bipar. Colisão e saída de faixa continuam com bipe.
- **Avisos do carro.** Com o OBD2: motor quente, bateria fraca ou sem carregar e tanque baixo.
- **Foto e "Salvar 30 s".** Dois botões na barra guardam o momento na galeria, no álbum DashLive. Num "FREIE!", o vídeo é salvo sozinho (dá para desligar). É a imagem ao vivo, em 640×360; a gravação completa continua no cartão da câmera.
- **Wi-Fi da câmera.** Toque em "Procurando a câmera" e digite a senha uma vez. No Android 13 ou mais novo, depois disso o app entra sozinho quando a câmera liga, mesmo com o Wi-Fi de casa por perto. Do Android 10 ao 12, o sistema pergunta a cada vez.
- **Janela flutuante.** A câmera pequena por cima do Waze ou do Maps, pelo botão Janela. Em Ajustes → Tela, dá para ela abrir sozinha ao sair do app (Android 12 ou mais novo).
- **Viagens.** Distância, tempo, média e velocidade máxima de cada uma, arquivo GPX para compartilhar ou salvar, e apagar.
- **Mapas offline.** Atualizar não apaga mais o mapa que você tem: ele só sai quando o novo chegou inteiro. Uma atualização que parou continua de onde estava.
- **App menor.** De 39 para 30 MB.

Correções:

- O limite de velocidade e o radar acompanham a rua também no estilo "sobre o vídeo". Antes o app podia seguir apitando por um limite antigo.
- A linha de avisos não vaza mais do cartão, e curva e radar vêm antes do nome da rua.
- A reprodução de uma viagem continua quando você sai do app e volta, e o GPS religa quando ela para.
- Alternar as câmeras continua com a Estrada aberta depois de sair e voltar.
- O traçado das ruas não sai mais do lugar antes das curvas.
- As viagens e a última posição ficam fora do backup do Google.
- O app não fecha mais com erro quando o Android encerra ou recria a tela com a Estrada 3D montada: por exemplo, ao mudar o tamanho da letra ou o idioma do aparelho.

Limitações conhecidas: **esta versão passou num Android emulado, com uma câmera de mentira; no tablet e no carro ela ainda não foi testada.** O aviso de colisão foi medido com vídeos públicos de outra câmera; com a A200 os números serão outros. O atraso da câmera limita o aviso em velocidade alta, e ele ainda é fraco para pedestres acima de 30 km/h e em curvas fechadas. A voz precisa de uma voz em português instalada no aparelho.

## DashLive 1.14.0

Layout novo e vidro nos cartões: a Estrada vira a tela principal, estilo painel de carro moderno.

- **Estrada em tela cheia.** O app abre direto na cena 3D ao redor do carro (ajuste "Abrir na Estrada", desligável em Ajustes → Tela). Um toque no botão principal troca cena ↔ vídeo grande.
- **Cartões de vidro flutuantes.** Estado da câmera, câmera principal, carro (OBD2) e atualização por cima da cena/vídeo, com vidro LiquidGlass desligável e desligado sozinho no modo economia.
- **Barra de baixo enxuta.** Poucos botões grandes: Estrada/Vídeo, Câmeras, Reconectar, Tela cheia e Ajustes. No celular, só ícones e sem cartões.
- **Ferramentas atualizadas por dentro** (AGP 9.5.3, Kotlin 2.5, Filament 1.82) para caber o vidro. Nenhuma permissão nova.

Honestidade da cena: ela desenha só o que a detecção/GPS/OBD sabem — sem veículo detectado, a rua fica limpa, nenhum carro é inventado. A câmera entrega um vídeo por vez, então lados e traseira ao mesmo tempo ainda não existem.

Limitações conhecidas: esta versão ainda NÃO foi testada no carro nem em aparelho real — publicada por decisão do dono antes do teste. A validação foi local (143 testes) e no CI da main. Se algo falhar na Estrada, no vidro, no OBD ou nos alertas, avise.

## DashLive 1.13.0

Padronização completa, a mesma rodada dos outros aplicativos: tela mais fluida, ajustes completos e mais privacidade.

- **90/120 FPS.** Em Ajustes → Tela e energia, escolha a taxa de atualização entre as que o aparelho oferece (na mesma resolução). Aparelho de taxa única não mostra escolha.
- **Modo economia.** Limita a tela a 60 Hz, a detecção a metade dos quadros e o brilho. O vídeo não muda.
- **Trava com biometria (opcional).** Desligada por padrão; ao ligar, pede digital ou a senha do aparelho ao abrir. Permissão nova: `USE_BIOMETRIC`, só para essa trava. Nenhuma outra permissão nova.
- **Backup dos ajustes.** Exportar e importar em JSON pelo seletor de arquivo. Endereço da câmera, URL personalizada, adaptador OBD e última posição nunca entram no backup.
- **Busca nos ajustes, atalhos e ícone temático.** Buscar função pelo nome; segurar o ícone abre Estrada, Câmeras ou Ajustes.
- **Sobre, novidades, agradecimentos, permissões explicadas e página de privacidade** dentro do app, além de introdução na primeira abertura, diagnóstico compartilhável (texto e arquivo), feedback e compartilhar o app.
- **Privacidade na tela (opcional)** e vibração dos botões liga/desliga.

Parciais honestos: o tema dinâmico muda só a cor de destaque (a base escura continua, porque é tela de carro); o inglês cobre só a parte nova dos Ajustes e os atalhos — o resto continua em português.

Limitações conhecidas: esta versão ainda NÃO foi testada no carro nem em aparelho real com a câmera. A validação foi local (143 testes) e no CI. Se algo falhar na Estrada, no OBD ou nos alertas, avise.

## DashLive 1.12.0

Avisos de estrada, viagens gravadas, cena 3D mais detalhada e novas opções de câmera.

- **Avisos à frente.** A barra da Estrada mostra a próxima curva, radares, semáforos e lombadas, com a distância.
- **Bipes de limite e radar.** Um bipe ao passar do limite de velocidade e dois bipes ao chegar a 300 m de um radar. Usam o volume do aviso de colisão e não tocam no modo silencioso.
- **Velocidade parado.** O ruído do GPS com o carro parado não aparece mais como velocidade.
- **Viagens gravadas.** Com a Estrada aberta, a viagem é gravada. Segure o botão Estrada para ver a lista (distância, média e tempo parado) e reproduzir uma viagem com o mapa.
- **Cena 3D.** Prédios com janelas, árvores, muros e cercas do OpenStreetMap, com sombra do sol. Os mapas offline baixados a partir desta versão também trazem esses detalhes.
- **Alternar câmeras.** Em Câmeras, "Alternar frontal e traseira" troca a lente a cada 3, 5 ou 10 s, também com a Estrada aberta.
- **Estado da câmera.** O selo mostra "AO VIVO • REC" quando a câmera está gravando e "SEM GRAVAR" quando não está. Se o app oficial trocar a lente, o DashLive volta para a lente escolhida. Sem a traseira conectada, o menu avisa.
- **Câmera do celular (teste).** Em Câmeras, a câmera traseira do celular pode ser usada no lugar da A200.

Limitações conhecidas: os bipes, a gravação e o replay ainda não foram testados com o carro andando. Os detalhes 3D só aparecem onde o OpenStreetMap tem prédios e árvores mapeados.

## DashLive 1.11.0

Estrada com rastreamento mais estável e avisos de rua.

- **Veículos mais estáveis.** Cada detecção vai para o veículo de menor custo (atribuição ótima), e um objeto só aparece depois de ser visto algumas vezes. Carros que passam perto não trocam de identidade.
- **Limite de velocidade.** A barra da Estrada mostra o limite da rua (pelo OpenStreetMap) e avisa quando você passa dele.
- **Placa de PARE.** Quando uma placa de PARE aparece perto, a barra mostra "PARE à frente".
- **Início automático.** Com o adaptador OBD2 conectado, a Estrada abre sozinha (pode ser desligado em Ajustes).
- **Modo noturno.** Com a Estrada aberta à noite, o brilho da tela diminui.
- **Aparelho quente.** Quando o tablet esquenta, a detecção roda em menos quadros, e a barra avisa.

Limitações conhecidas: a verificação de movimento e os sinais de neblina, portas, freio e volante ainda não estão prontos. A Estrada com o cabo conectado ao carro ainda precisa ser testada.

## DashLive 1.10.0

Estrada mais limpa e diagnóstico para gravações.

- **Diagnóstico de gravação.** Em Ajustes → Diagnóstico, liga o registro de dados (CSV, uma linha por objeto detectado) e uma foto a cada 3 s, para análise depois.
- **Estrada.** O seu carro não aparece mais na Estrada. As faixas da 3D ficaram mais largas, e veículos muito perto são desenhados com distância mínima.
- **Caminhões próximos.** Um caminhão a menos de 15 m é desenhado como carro, para evitar um bloco colado na câmera.
- **Filtro de falsos positivos.** Caixas muito pequenas (postes, reflexos) são descartadas.
- **Modo de teste com a câmera do celular** (só no build de debug). Abre em 2D, com o vídeo preenchendo a tela.

Limitações conhecidas: a cena 3D com a câmera do celular ainda não reflete a posição real dos veículos; a validação com a A200 no carro ainda precisa ser feita.

## DashLive 1.9.1

Correções na Estrada com trânsito real.

- **Carros estacionados.** Veículos fora da pista ficam no acostamento, em fileiras com posições diferentes, e não mais na faixa da direita.
- **Curvas mais suaves.** O traçado das ruas é suavizado, mantendo o mesmo número de pontos.
- **Alerta de colisão.** Carros vindo de frente (contramão) não disparam mais o alerta.

Limitações conhecidas: pistas separadas por canteiro ainda são desenhadas como uma pista só, e a regra de carros de frente funciona à noite, não de dia.

## DashLive 1.9.0

Estrada com mais trânsito, carros vindo de frente e correções visuais.

- **Carros na faixa.** Veículos ficam sempre no centro da faixa, dentro do asfalto.
- **Visual mais limpo.** Carros em tons de cinza, cartão da Estrada só com o nome da rua. Os números de detecção ficam só no build de teste.
- **Novos veículos.** Caminhão longo e ônibus usam um modelo de caminhão mais comprido.
- **Ultrapassagem.** A Estrada mostra carros passando pela faixa da esquerda.
- **Carros de frente (experimental).** Carro que vem de frente, com faróis brancos, aparece virado para você na faixa da esquerda. A detecção ainda precisa de calibração com vídeo real.
- **Câmera de ré.** Em Ajustes → Câmera de ré, você pode mostrar a traseira ao ligar a seta. O padrão é desligado, e o tempo depois da seta é configurável. A Estrada também funciona com a lente de ré.
- **Ajustes → Sobre.** Endereço, motor de vídeo e versão saíram da tela principal.
- **Rota de teste (build de teste).** Anda por um arquivo GeoJSON a 60 km/h.
- **Etiquetas de distância.** Não se sobrepõem mais, e um objeto que sumiu não mantém etiqueta.

Limitações conhecidas:
- O alerta de colisão (FCW) ainda trata carro de frente como qualquer objeto. Pode disparar com um carro vindo de frente na sua faixa.
- Os números dos carros de frente e das lanternas precisam de calibração com vídeo real.
- A câmera de ré e a troca pela seta ainda não foram testadas no carro.

## DashLive 1.8.1

Correções na Estrada 3D, no aviso de Wi-Fi da câmera e no layout do painel.

- **Estrada 3D.** Se a renderização falhar, a Estrada volta para a cena 2D e registra o erro, em vez de continuar tentando desenhar. No modo demonstração, a velocidade simulada de 62 km/h é sempre aplicada.
- **Wi-Fi da câmera.** Enquanto o tablet procura a câmera, a Estrada mostra "Procurando veículos." Tocar no cartão de status abre o painel de Wi-Fi do Android.
- **Painel.** No tablet, o aviso de estado deixa de cobrir a tela quando a Estrada está aberta.
- **Build de debug.** Não mostra o botão de atualização e não verifica atualizações automaticamente.
- **Teste de Estrada.** Branches `fix/*` geram também um APK separado (`DashLive-estrada.apk`) para testes isolados.

Validação: testes unitários (70) e build de debug passaram. O comportamento no tablet e no carro ainda aguarda teste.

## DashLive 1.8.0

Esta versão estável traz mapas offline, controles compactos para celular e dois alertas experimentais que usam a câmera frontal da 70mai A200.

- **Mapas offline.** Em **Ajustes → Mapas offline**, escolha a região pela localização ou por um link do OpenStreetMap. Se o download for interrompido, o app aproveita os blocos já salvos. A Estrada consulta o pacote local antes da internet.
- **Câmeras e controles.** O botão **Câmeras** alterna entre a frontal e a traseira. No celular, as cinco ações principais ficam na barra compacta. OBD2, diagnóstico, atualização e Android Auto ficam em **Ajustes → Outros**.
- **Colisão frontal (FCW).** A estimativa de distância leva em conta a lente de 130° da A200 e a posição lateral do objeto em relação ao carro.
- **Saída de faixa (LDW).** Acima de 30 km/h, o app usa as duas marcações da pista para avaliar a saída de faixa. Quando a seta está disponível pelo OBD, o app suprime o aviso para o lado sinalizado.
- **Som.** Os bipes usam o volume de mídia e podem tocar no modo vibrar. No modo silencioso, os avisos ficam sem som.

### Instalação e atualização

Baixe **DashLive-v1.8.0.apk** nos arquivos desta release. Quem já usa a v1.7.0 ou a prévia v1.8.0-rc.1 também pode atualizar pelo próprio DashLive, com acesso à internet. A versão de distribuição usa o pacote `com.dashlive.app`.

### Validação

O teste no Galaxy Tab S9 FE cobre a demonstração do LDW e a leitura offline de 25 blocos de Wanderlândia, com 253 vias e aproximadamente 0,3 MB. A assistência começa desligada. A precisão dos alertas e a audibilidade dos bipes em trajeto real com a A200, assim como o teste físico no Galaxy S24 FE, ainda aguardam validação.
