# Fold4 LLM — App para Reloj Xiaomi (Vela OS / Redmi Watch 6)

Esta carpeta contiene el proyecto completo **Xiaomi Vela JS QuickApp** (`.rpk`) para el **Redmi Watch 6** (y relojes Xiaomi con Vela OS / HyperOS Watch) que se comunica por Bluetooth con **Fold4 MoE LLM** en el Xiaomi MIX Fold 4.

## Cómo funciona la arquitectura Bridge (3 capas)

1. **Audio Bluetooth HFP/SCO (funciona hoy mismo sin instalar app en el reloj):**
   - El Redmi Watch 6 dispone de micrófono y altavoz integrados mediante perfil Bluetooth HFP/SCO.
   - Al pulsar **`🎙 Voz en reloj`** (desde el chat, ajustes o desde la notificación interactiva del reloj), la app enruta el micrófono y el TTS al reloj: hablas al reloj → el LLM local del Fold 4 responde → escuchas la respuesta en el altavoz del reloj y la lees en pantalla.
2. **Notificación interactiva (`RemoteInput` + HyperOS / Gadgetbridge — funciona hoy mismo):**
   - Compatible con **Gadgetbridge** y el espejo nativo de notificaciones de HyperOS.
   - Permite responder/preguntar desde el reloj y recibir el texto de la respuesta directamente en la pantalla del Redmi Watch 6.
3. **Bridge Bluetooth JSON bidireccional (`RFCOMM/SPP` + `BLE GATT f41d4000`) + App Vela OS (`.rpk`):**
   - Servicio UUID: `f41d4000-1111-4000-8000-00805f9b34fb`
   - TX Notify (Teléfono → Reloj): `f41d4001-1111-4000-8000-00805f9b34fb`
   - RX Write (Reloj → Teléfono): `f41d4002-1111-4000-8000-00805f9b34fb`
   - Protocolo JSON (UTF-8 delimitado por `\n`):
     - Reloj → Teléfono: `{"type":"voice_start","id":"1","reply":"BOTH"}` o `{"type":"prompt","id":"1","text":"...","reply":"TEXT|AUDIO|BOTH"}`
     - Teléfono → Reloj: `{"type":"status","state":"listening|thinking|speaking|idle","model":"..."}`, `{"type":"transcript",...}`, `{"type":"chunk",...}`, `{"type":"done","text":"...","tok_s":"35.2"}`

## Compilación de la app `.rpk` para Redmi Watch 6 (Xiaomi Vela AIoT-IDE)

1. Abre la carpeta `watch-app/vela-fold4-llm/` en **Xiaomi AIoT-IDE** (entorno oficial de Xiaomi Vela QuickApp).
2. Selecciona el perfil de pantalla rectangular (`432x514` / Redmi Watch).
3. Firma el paquete `.rpk` con la misma clave/package `com.fold4llm.app` si vas a usar `@system.interconnect` a través de Mi Fitness + SDK propietario `xms-wearable-lib.aar` de Xiaomi.
4. Instala el `.rpk` generado en el reloj mediante AIoT-IDE o el gestor Vela compatible.
