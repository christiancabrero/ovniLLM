<p align="center">
  <img src="docs/assets/ovnillm-logo.svg" width="96" alt="ovniLLM Logo" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/assets/ovnibridge-logo.svg" width="96" alt="ovniBridge Logo" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/assets/ovniapp-logo.svg" width="96" alt="ovniAPP Logo" />
</p>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>Android &amp; Xiaomi Vela スマートウォッチ（Redmi Watch 6 など）向け 100% オフラインローカル AI スイート</strong><br/>
  ARM64 Android 端末上で GGUF モデル（MoE・ビジョン・コーディング・翻訳・サイバーセキュリティ）をローカル実行し、ウォッチの Bluetooth HFP/SCO マイク、QWERTY キーボード、通知、Google マップナビ、Uptime 監視と連携します。
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a> · <a href="README.zh.md">中文</a> · <a href="README.ja.md">日本語</a>
</p>

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="ovniLLM ローカルチャット" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="ovniLLM GGUF モデルマネージャー" />
</p>
<p align="center">
  <em>左：ovniLLM ローカルチャット、ブラウザエージェント、ギャラリー画像インスペクター。右：翻訳・コード・ビジョン・エージェント・セキュリティ・各ファミリー（Qwen / Gemma / DeepSeek / Nvidia / Unsloth / Jan / Phi）対応の GGUF モデル管理画面。</em>
</p>

<p align="center">
  <img src="docs/screenshots/ovniapp-reloj.png" width="28%" alt="ovniAPP Reloj" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-qwerty.png" width="28%" alt="ovniAPP LLM QWERTY" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-llm-resp.png" width="28%" alt="ovniAPP LLM Respuesta" />
</p>
<p align="center">
  <em>ovniAPP（Xiaomi Vela 432×514）：時計・システム設定、QWERTY キーボード＋音声入力、全文表示・コード取得ビュー。</em>
</p>


## インストール手順
1. [Releases](../../releases) から **`ovniLLM-v1.0.0.apk`**、**`ovniBridge-v1.0.0.apk`**、**`ovniAPP-v1.0.0.rpk`** をダウンロードします。
2. **Gadgetbridge での初回インストール：** 32 桁の 16 進 **AuthKey** を使って Xiaomi Vela ウォッチを Gadgetbridge とペアリングし、ファイルインストーラーから `ovniAPP-v1.0.0.rpk` をインストールします。
3. **ovniBridge での直接運用：** Gadgetbridge を停止して **ovniBridge** を開き、**Mi Fitness AuthKey を確認** からキーを確認・入力して接続します。

ライセンス：**Apache-2.0**（完全ローカル・プライバシー保護設計）。
