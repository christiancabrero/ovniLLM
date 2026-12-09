<table align="center">
  <tr>
    <td align="center" width="170">
      <img src="docs/assets/ovnillm-logo.svg" width="88" alt="ovniLLM Logo" /><br/>
      <strong>ovniLLM</strong><br/><sub>Android 大模型 App</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovnibridge-logo.svg" width="88" alt="ovniBridge Logo" /><br/>
      <strong>ovniBridge</strong><br/><sub>Android 手表桥接</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovniapp-logo.svg" width="66" alt="ovniAPP Watch Icon" /><br/>
      <strong>ovniAPP</strong><br/><sub>手表 .rpk（圆形图标）</sub>
    </td>
  </tr>
</table>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>Android + 小米 Vela 手表（Redmi Watch 6 等）100% 本地离线 AI 套件</strong><br/>
  在任意 ARM64 Android 设备上本地运行 GGUF 大模型（MoE、视觉、编程、翻译、网络安全），支持手表蓝牙 HFP/SCO 麦克风语音提问、QWERTY 键盘、分应用通知、Google 地图导航与 Uptime 监控。
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a> · <a href="README.zh.md">中文</a> · <a href="README.ja.md">日本語</a>
</p>

### ovniLLM — Android 本地大模型 App

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="ovniLLM 本地对话" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="ovniLLM 智能模型库" />
</p>
<p align="center">
  <em>左：ovniLLM 本地对话、浏览器代理与相册/信息图视觉分析。右：支持按用途（翻译、代码、视觉、Agent、安全）与家族（Qwen、Gemma、DeepSeek、Nvidia、Unsloth、Jan、Phi）筛选的 GGUF 模型管理器。</em>
</p>

### ovniBridge — Android 手表桥接 App（ADB 实机截图）

<p align="center">
  <img src="docs/screenshots/ovnibridge-apps.png" width="31%" alt="ovniBridge Apps .rpk Manager" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-uptime.png" width="31%" alt="ovniBridge Uptime Monitor" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-archivos.png" width="31%" alt="ovniBridge File Sender" />
</p>
<p align="center">
  <em>左：Vela .rpk 应用管理（ovniAPP）。中：内置 Uptime 监控与 1 个月 / 1 年按月图表。右：高清图片、MP3 与文档（.txt/.html/.json/.csv）发送。</em>
</p>

### ovniAPP — 小米 Vela 手表端（.rpk）

<p align="center">
  <img src="docs/screenshots/ovniapp-reloj.png" width="28%" alt="ovniAPP Reloj" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-qwerty.png" width="28%" alt="ovniAPP LLM QWERTY" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-resp.png" width="28%" alt="ovniAPP LLM Respuesta" />
</p>
<p align="center">
  <em>ovniAPP（小米 Vela 432×514）：手表系统与亮度控制、QWERTY 键盘与语音输入、完整回答与代码提取。</em>
</p>

<p align="center">
  <img src="docs/screenshots/ovniapp-models.png" width="28%" alt="ovniAPP Models" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-images.png" width="28%" alt="ovniAPP Images" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-mp3.png" width="28%" alt="ovniAPP MP3" />
</p>
<p align="center">
  <em>ovniAPP（432×514）：手表端 GGUF 模型切换、高清图片查看与同步、支持表冠调节音量的 MP3 播放器。</em>
</p>


## 快速安装指南
1. 从 [Releases](../../releases) 下载 **`ovniLLM-v1.0.0.apk`**、**`ovniBridge-v1.0.0.apk`** 和 **`ovniAPP-v1.0.0.rpk`**。
2. **首次通过 Gadgetbridge 安装手表端：** 在 Gadgetbridge 中使用 32 位十六进制 **AuthKey** 配对小米 Vela 手表，然后用固件/文件安装器刷入 `ovniAPP-v1.0.0.rpk`。
3. **使用 ovniBridge 独立连接：** 停止 Gadgetbridge 后打开 **ovniBridge**，点击 **检查 Mi Fitness 密钥** 获取或填入本地 AuthKey，即可直连手表安装 `ovniAPP.rpk`、表盘、通知和 Uptime 监控。

开源协议：**Apache-2.0**（100% 本地运行，无云端上传）。
