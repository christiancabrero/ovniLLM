<table align="center">
  <tr>
    <td align="center" width="170">
      <img src="docs/assets/ovnillm-logo.svg" width="88" alt="ovniLLM Logo" /><br/>
      <strong>ovniLLM</strong><br/><sub>App Android LLM</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovnibridge-logo.svg" width="88" alt="ovniBridge Logo" /><br/>
      <strong>ovniBridge</strong><br/><sub>App Android Bridge</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovniapp-logo.svg" width="66" alt="ovniAPP Watch Icon" /><br/>
      <strong>ovniAPP</strong><br/><sub>App Montre .rpk (Circulaire)</sub>
    </td>
  </tr>
</table>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>Suite IA 100% hors-ligne pour Android &amp; montres Xiaomi Vela (Redmi Watch 6 et compatibles)</strong><br/>
  Exécutez des modèles GGUF locaux (LLM, MoE, Vision, Code, Traduction, Cybersécurité) sur Android ARM64 avec micro montre Bluetooth HFP/SCO, clavier QWERTY, notifications granulaires, Google Maps et moniteur Uptime.
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a> · <a href="README.zh.md">中文</a> · <a href="README.ja.md">日本語</a>
</p>

### ovniLLM — App Android LLM Local

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="Chat local ovniLLM" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="Catalogue GGUF intelligent" />
</p>
<p align="center">
  <em>À gauche : Chat local ovniLLM avec Agent Web et Inspecteur d'images/infographies. À droite : Gestionnaire de modèles GGUF avec filtres intelligents (Traduction, Code, Vision, Agent/Web, Cyber/IT, Qwen, Gemma, DeepSeek, Nvidia, Unsloth, Jan, Phi).</em>
</p>

### ovniBridge — App Android Watch Bridge (Captures ADB)

<p align="center">
  <img src="docs/screenshots/ovnibridge-apps.png" width="31%" alt="ovniBridge Apps .rpk Manager" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-uptime.png" width="31%" alt="ovniBridge Uptime Monitor" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-archivos.png" width="31%" alt="ovniBridge File Sender" />
</p>
<p align="center">
  <em>À gauche : Gestionnaire d'apps Vela (.rpk). Au centre : Moniteur Uptime avec horodatage et historique 1 Mois / 1 An. À droite : Envoi d'images HD, MP3 et documents (.txt/.html/.json/.csv).</em>
</p>

### ovniAPP — App Montre Xiaomi Vela (.rpk)

<p align="center">
  <img src="docs/screenshots/ovniapp-reloj.png" width="28%" alt="ovniAPP Reloj" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-qwerty.png" width="28%" alt="ovniAPP LLM QWERTY" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-resp.png" width="28%" alt="ovniAPP LLM Respuesta" />
</p>
<p align="center">
  <em>ovniAPP (Xiaomi Vela 432×514) : Montre & Système, Clavier QWERTY + Voix (LLM → Preguntar), et vue Réponse complète / Code.</em>
</p>

<p align="center">
  <img src="docs/screenshots/ovniapp-models.png" width="28%" alt="ovniAPP Models" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-images.png" width="28%" alt="ovniAPP Images" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-mp3.png" width="28%" alt="ovniAPP MP3" />
</p>
<p align="center">
  <em>ovniAPP (432×514) : Sélecteur de modèles GGUF sur montre, Visionneuse d'images HD et Lecteur MP3 avec volume à la couronne.</em>
</p>


## Installation
1. Téléchargez **`ovniLLM-v1.0.0.apk`**, **`ovniBridge-v1.0.0.apk`** et **`ovniAPP-v1.0.0.rpk`** depuis les [Releases](../../releases).
2. **Première installation via Gadgetbridge :** associez votre montre Xiaomi Vela avec votre **AuthKey** 32 hex (guide Gadgetbridge), puis envoyez `ovniAPP-v1.0.0.rpk` via l'installeur de fichiers Gadgetbridge.
3. **Mode autonome avec ovniBridge :** arrêtez Gadgetbridge, ouvrez **ovniBridge**, vérifiez votre clé via **Vérifier la clé Mi Fitness**, connectez la montre et gérez `ovniAPP.rpk`, cadrans, notifications et Uptime.

Licence **Apache-2.0** — 100% local, aucune donnée personnelle collectée.
