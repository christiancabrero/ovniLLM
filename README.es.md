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
      <strong>ovniAPP</strong><br/><sub>App Reloj .rpk (Circular)</sub>
    </td>
  </tr>
</table>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>Suite de IA 100% Local para Android y Relojes Xiaomi Vela (Redmi Watch 6 y compatibles)</strong><br/>
  Ejecuta modelos GGUF (LLM, MoE, Visión, Código, Traducción y Ciberseguridad) sin nube en cualquier Android ARM64, con control por voz desde el micrófono del reloj, teclado QWERTY, notificaciones granulares, Google Maps, monitor Uptime y gestor de archivos.
</p>

<p align="center">
  <strong>Idiomas:</strong>
  <a href="README.md">English</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.zh.md">中文</a> ·
  <a href="README.ja.md">日本語</a>
</p>

---

## Capturas

### ovniLLM — App Android LLM Local

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="Chat local ovniLLM con Agente Web e Inspector de Imágenes" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="Catálogo GGUF inteligente y filtros por familia" />
</p>
<p align="center">
  <em>Izquierda: Chat local en ovniLLM con telemetría RAM/térmica, Agente de Navegador (Web/Pestañas) e Inspector de Galería/Infografías. Derecha: Gestor GGUF con etiquetas automáticas (Traducción, Código, Visión, Agente/Web, Cyber/IT, MoE, NPU) y filtros por familia (Qwen, Gemma, DeepSeek, Nvidia, Unsloth, Jan, Phi, Granite, LFM).</em>
</p>

### ovniBridge — App Android Watch Bridge (Capturas reales por ADB)

<p align="center">
  <img src="docs/screenshots/ovnibridge-apps.png" width="31%" alt="ovniBridge Apps .rpk Manager" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-uptime.png" width="31%" alt="ovniBridge Uptime Monitor" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-archivos.png" width="31%" alt="ovniBridge File Sender" />
</p>
<p align="center">
  <em>Izquierda: Gestor de Apps Vela (.rpk / `ovniAPP`). Centro: Monitor Uptime con fecha/hora de pings e historial 24 / 1 Mes / 1 Año por meses. Derecha: Envío de Imágenes HD, MP3 y documentos (.txt/.html/.json/.csv).</em>
</p>

### ovniAPP — App de Reloj Xiaomi Vela (.rpk)

<p align="center">
  <img src="docs/screenshots/ovniapp-reloj.png" width="28%" alt="ovniAPP Reloj" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-qwerty.png" width="28%" alt="ovniAPP LLM QWERTY" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-resp.png" width="28%" alt="ovniAPP LLM Respuesta" />
</p>
<p align="center">
  <em>ovniAPP (Xiaomi Vela 432×514): Reloj y Sistema (batería, brillo y toque), Teclado QWERTY y Voz reloj/móvil (LLM → Preguntar), y vista de Respuesta completa / Pedir código.</em>
</p>

<p align="center">
  <img src="docs/screenshots/ovniapp-models.png" width="28%" alt="ovniAPP Models" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-images.png" width="28%" alt="ovniAPP Images" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-mp3.png" width="28%" alt="ovniAPP MP3" />
</p>
<p align="center">
  <em>ovniAPP (432×514): Selector de modelos GGUF desde el reloj (LLM → Configurar), Visor HD e Imágenes sincronizadas (Imagenes) y Reproductor MP3 con volumen por corona (Musica).</em>
</p>


---

## Instalación paso a paso

### 1. Instalar las apps en Android (desde [Releases](../../releases))
1. Descarga **`ovniLLM-v1.0.0.apk`** y **`ovniBridge-v1.0.0.apk`**.
2. Instálalas en cualquier smartphone o tablet Android ARM64.
3. Abre **ovniLLM → Modelos** y descarga un modelo GGUF o importa tus propios `.gguf` sin duplicar espacio.

### 2. Instalar `ovniAPP.rpk` primero con Gadgetbridge (o directamente con `ovniBridge`)
1. Si ya usas **Gadgetbridge**, empareja tu reloj Xiaomi Vela usando tu **AuthKey** de 32 dígitos hex ([guía oficial de Gadgetbridge](https://gadgetbridge.org/basics/pairing/xiaomi-authkey/)).
2. Comparte **`ovniAPP-v1.0.0.rpk`** con Gadgetbridge (Instalador de firmware/archivos) para instalarla en el reloj.
3. Para usar **ovniBridge** de forma independiente (sin Mi Fitness ni Gadgetbridge), detén Gadgetbridge, abre **ovniBridge**, pulsa **Comprobar AuthKey en Mi Fitness** (o pega tu AuthKey local) y pulsa **Conectar al reloj**. Desde la pestaña **Apps** podrás instalar/actualizar **`ovniAPP.rpk`**, esferas, imágenes, MP3 y monitores Uptime.

---

## Privacidad y Licencia
100% local, sin telemetría ni claves personales en el repositorio. Licencia **Apache-2.0**.
