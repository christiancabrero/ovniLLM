<table align="center">
  <tr>
    <td align="center" width="170">
      <img src="docs/assets/ovnillm-logo.svg" width="88" alt="ovniLLM Logo" /><br/>
      <strong>ovniLLM</strong><br/><sub>Android LLM App<br/>(APK)</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovnibridge-logo.svg" width="88" alt="ovniBridge Logo" /><br/>
      <strong>ovniBridge</strong><br/><sub>Android Watch Bridge<br/>(APK)</sub>
    </td>
    <td align="center" width="180">
      <br/><img src="docs/assets/ovniapp-logo.svg" width="48" alt="ovniAPP Watch Icon" /><br/><br/>
      <strong>ovniAPP</strong><br/><sub>Smart Watch App<br/>(RTOS Vela APP)(.rpk)</sub><br/><br/>
    </td>
  </tr>
</table>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>100% Offline On-Device LLM Suite for Android + Xiaomi Vela Smartwatches (Redmi Watch 6 &amp; more)</strong><br/>
  Run GGUF LLMs, MoE, Vision, Coding, Translation &amp; Cybersecurity models locally on Android (CPU ARMv9 / OpenCL / Qualcomm Hexagon NPU) with hands-free smartwatch voice, QWERTY keyboard, live notifications, Google Maps nav, Uptime monitor &amp; media sync.
</p>

<p align="center">
  <strong>Languages:</strong>
  <a href="README.md">English</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.zh.md">中文</a> ·
  <a href="README.ja.md">日本語</a>
</p>

---

## Components

| App | Platform | Role |
| :--- | :--- | :--- |
| **ovniLLM** (`ovniLLM-v1.0.0.apk`) | Any ARM64 Android 10–16 | On-device `llama.cpp` + `whisper.cpp` LLM runtime (CPU / OpenCL / Hexagon NPU), smart GGUF model manager, local code interpreter (HTML/JS/Python), Browser Agent, and Gallery/Infographic Vision Inspector. |
| **ovniBridge** (`ovniBridge-v1.0.0.apk`) | Any Android 10–16 | Lightweight standalone Bluetooth Classic SPP V2 + AES-128-CCM bridge for Xiaomi Vela watches. Manages `.rpk` apps, watchfaces, granular per-app notifications, Google Maps turn-by-turn, Uptime Robot monitor, HD image/MP3 sync, offline LLM translator, screen mirroring &amp; Mi Fitness AuthKey scanner. |
| **ovniAPP** (`ovniAPP-v1.0.0.rpk`) | Xiaomi Vela OS (Redmi Watch 6 / compatible) | Watch QuickApp with Bluetooth HFP/SCO watch mic (`Voz reloj`), phone mic (`Voz movil`), adapted QWERTY keyboard (`Teclado`), remote LLM model switcher (`Configurar`), image zoom gallery, MP3 player with crown volume, Uptime monitor/editor, translator, GPS nav &amp; system/brightness controls. |

---

## Screenshots

### ovniLLM — Android On-Device LLM

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="ovniLLM Chat, Browser Agent and Image Inspector" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="ovniLLM Smart GGUF Model Catalog and Family Filters" />
</p>
<p align="center">
  <em>Left: ovniLLM local chat with live RAM/thermal telemetry, Browser Agent (Web/Tabs) and Gallery/Infographic Vision Inspector. Right: Smart GGUF Model Manager with auto-tagged categories (Translation, Coding, Vision, Agent/Web, Cyber/IT, MoE, NPU) and family filters (Qwen, Gemma, DeepSeek, Nvidia, Unsloth, Jan, Phi, Granite, LFM).</em>
</p>

### ovniBridge — Android Watch Bridge (ADB Screenshots)

<p align="center">
  <img src="docs/screenshots/ovnibridge-apps.png" width="31%" alt="ovniBridge Apps .rpk Manager" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-uptime.png" width="31%" alt="ovniBridge Uptime Monitor" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-archivos.png" width="31%" alt="ovniBridge File Sender" />
</p>
<p align="center">
  <em>Left: Vela .rpk App Manager (`ovniAPP`). Center: Built-in Uptime Robot monitor with ping timestamps and 24-ping / 1-Month / 1-Year monthly charts. Right: Watch File Sender (HD images, MP3s, .txt/.html/.json/.csv).</em>
</p>

### ovniAPP — Xiaomi Vela Smartwatch (.rpk)

<p align="center">
  <img src="docs/screenshots/ovniapp-reloj.png" width="28%" alt="ovniAPP Reloj" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-qwerty.png" width="28%" alt="ovniAPP LLM QWERTY" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-resp.png" width="28%" alt="ovniAPP LLM Respuesta" />
</p>
<p align="center">
  <em>ovniAPP (Xiaomi Vela 432×514): Watch & System controls (Reloj), QWERTY Keyboard + Voice modes (LLM → Preguntar), and Full/Code Reply view (Ver completa / Pedir codigo).</em>
</p>

<p align="center">
  <img src="docs/screenshots/ovniapp-models.png" width="28%" alt="ovniAPP Models" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-images.png" width="28%" alt="ovniAPP Images" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-mp3.png" width="28%" alt="ovniAPP MP3" />
</p>
<p align="center">
  <em>ovniAPP (432×514): On-watch GGUF Model Switcher (LLM → Configurar), HD Image Viewer &amp; Sync (Imagenes), and MP3 Player with crown volume control (Musica).</em>
</p>


---

## Quick Start & Installation

### 1. Install Android Apps (from [Releases](../../releases))
1. Download **`ovniLLM-v1.0.0.apk`** and **`ovniBridge-v1.0.0.apk`** from the latest GitHub Release.
2. Install both APKs on any ARM64 Android device (Snapdragon, MediaTek, Exynos, or Tensor).
3. Open **ovniLLM** → **Models** to download a curated GGUF model (or import your own `.gguf` via SAF without duplicating storage).

### 2. Install `ovniAPP.rpk` on Your Watch (Step-by-Step)

#### Option A — First-Time Install via Gadgetbridge (Recommended if you already use Gadgetbridge)
1. Pair your Xiaomi Vela watch (e.g., Redmi Watch 6) with **Gadgetbridge** using your 32-hex Xiaomi **AuthKey** (see [Gadgetbridge Xiaomi AuthKey Guide](https://gadgetbridge.org/basics/pairing/xiaomi-authkey/)).
2. Download **`ovniAPP-v1.0.0.rpk`** to your phone.
3. In Gadgetbridge, tap the watch's **Firmware / File Installer** (or share `ovniAPP-v1.0.0.rpk` directly to Gadgetbridge) and confirm installation.
4. Once installed, you can switch to **ovniBridge** (stop Gadgetbridge first so Bluetooth RFCOMM channel 5 is free).

#### Option B — Direct Install via `ovniBridge` (No Mi Fitness or Gadgetbridge needed)
1. Open **ovniBridge**, grant Bluetooth &amp; Notification permissions, and select your paired watch.
2. Enter your 32-hex **AuthKey** (stored strictly locally on-device) or tap **Check Mi Fitness AuthKey** to inspect local Mi Fitness logs and view OS-specific Gadgetbridge steps.
3. Tap **Connect to Watch**, go to the **Apps** tab, and install **`ovniAPP-v1.0.0.rpk`** directly over Bluetooth SPP V2.

---

## Highlights & Supported Models
- **Zero Cloud, Zero Telemetry:** Prompts, voice recordings (`whisper.cpp`), AuthKeys, and model weights never leave your device.
- **Curated Lightweight GGUF Library:** Includes **Gemma 4 (E2B / E4B)**, **Gemma 3 12B Ultracompact**, **TranslateGemma 4B/12B**, **Microsoft Phi-4 Mini**, **Qwen2.5-Coder (1.5B/3B/7B)**, **Qwen3 (0.6B–4B)**, **DeepSeek-R1-Distill &amp; DeepSeek-Coder-V2-Lite MoE**, **Lily-Cybersecurity 7B**, **NVIDIA Nemotron-Mini 4B / Nano 8B**, **Jan-v1 / Jan-Nano 4B**, **Unsloth Dynamic Quants**, **SmolVLM 500M**, **IBM Granite 4.0 H-Tiny**, and **LiquidAI LFM2.5 MoE**.
- **Hands-Free Smartwatch Voice (Even Screen Off):** Tap **Voz reloj** on `ovniAPP` → `ovniBridge` wakes `ovniLLM` → Android opens Bluetooth HFP/SCO to your watch microphone → `whisper.cpp` transcribes → local LLM replies on screen + speaker.
- **Multilingual:** Automatically adapts to **English, Español, Français, 中文, and 日本語**.

---

## License
Apache-2.0 — Built for open, private, local AI on mobile and wearable hardware.
