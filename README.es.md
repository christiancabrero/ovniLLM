<p align="center">
  <img src="docs/assets/ovnillm-logo.svg" width="96" alt="Logo ovniLLM" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/assets/ovnibridge-logo.svg" width="96" alt="Logo ovniBridge" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/assets/ovniapp-logo.svg" width="96" alt="ovniAPP Logo" />
</p>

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

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="Chat local ovniLLM con Agente Web e Inspector de Imágenes" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="Catálogo GGUF inteligente y filtros por familia" />
</p>
<p align="center">
  <em>Izquierda: Chat local en ovniLLM con telemetría RAM/térmica, Agente de Navegador (Web/Pestañas) e Inspector de Galería/Infografías. Derecha: Gestor GGUF con etiquetas automáticas (Traducción, Código, Visión, Agente/Web, Cyber/IT, MoE, NPU) y filtros por familia (Qwen, Gemma, DeepSeek, Nvidia, Unsloth, Jan, Phi, Granite, LFM).</em>
</p>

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
