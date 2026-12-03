# Privacidade

O **ShadowAuto** **não possui contas, anúncios, rastreadores ou telemetria**, e não envia seus dados a nenhum servidor próprio.

## Dados utilizados e finalidade

| Dado | Finalidade | Sai do aparelho? |
|---|---|---|
| Localização (GPS) | Velocímetro, alerta de velocidade, computador de bordo (Trip A/B), mapa, clima e lembretes por km (apenas a distância percorrida é salva localmente) | Para mapas online, os servidores de mapas recebem apenas os blocos da região exibida. Para o clima, coordenadas aproximadas são enviadas ao [Open-Meteo](https://open-meteo.com) e, se necessário, ao [BigDataCloud](https://www.bigdatacloud.com) para identificar a cidade. |
| Faixa em reprodução | Exibir título, artista e capa no player | Não, exceto se você ativar *Ajustes → Música → Buscar capas na internet*: nesse caso, apenas título e artista são consultados em [MusicBrainz](https://musicbrainz.org), iTunes ou Deezer para baixar a capa localmente. |
| Foto do veículo | Exibir na tela inicial | Não. Processada e salva apenas no aparelho. |
| Lista de apps instalados | Atalhos e gaveta de aplicativos | Não. |
| Dados do motor (OBD-II), VIN e códigos de falha | Tela de veículo e alertas, quando um scanner estiver conectado | Não, salvo se você configurar uma chave de API de IA opcional em *Veículo → ⚙*. |

## Conexões de rede opcionais

- **Mapas online:** OpenStreetMap, OpenTopoMap e Esri.
- **Mapas offline:** download de arquivos `.map` via `download.mapsforge.org`.
- **Clima:** Open-Meteo e BigDataCloud.
- **Atualizações:** GitHub Releases (`api.github.com`, `raw.githubusercontent.com`) e jsDelivr. Pode ser desativado em *Ajustes → Sobre*.

## Permissões

- **Acessibilidade** (*Capa do Android Auto*): opcional, lê apenas a notificação do Open Headunit para exibir a capa do álbum.
- **Acesso a notificações** (Android 5+): opcional, lê metadados dos players instalados (Spotify, Amazon Music, YouTube Music).
- **Armazenamento / Áudio:** opcional, para ler MP3 locais, mapas offline e salvar backups em USB.
