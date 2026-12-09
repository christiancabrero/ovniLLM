<table align="center">
  <tr>
    <td align="center" width="170">
      <img src="docs/assets/ovnillm-logo.svg" width="88" alt="ovniLLM Logo" /><br/>
      <strong>ovniLLM</strong><br/><sub>Android LLM アプリ</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovnibridge-logo.svg" width="88" alt="ovniBridge Logo" /><br/>
      <strong>ovniBridge</strong><br/><sub>Android ブリッジ</sub>
    </td>
    <td align="center" width="170">
      <img src="docs/assets/ovniapp-logo.svg" width="66" alt="ovniAPP Watch Icon" /><br/>
      <strong>ovniAPP</strong><br/><sub>ウォッチ .rpk（円形アイコン）</sub>
    </td>
  </tr>
</table>

<h1 align="center">ovniLLM · ovniBridge · ovniAPP</h1>

<p align="center">
  <strong>Android &amp; Xiaomi Vela スマートウォッチ（Redmi Watch 6 など）向け 100% オフラインローカル AI スイート</strong><br/>
  ARM64 Android 端末上で GGUF モデル（MoE・ビジョン・コーディング・翻訳・サイバーセキュリティ）をローカル実行し、ウォッチの Bluetooth HFP/SCO マイク、QWERTY キーボード、通知、Google マップナビ、Uptime 監視と連携します。
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.es.md">Español</a> · <a href="README.fr.md">Français</a> · <a href="README.zh.md">中文</a> · <a href="README.ja.md">日本語</a>
</p>

### ovniLLM — Android ローカル LLM アプリ

<p align="center">
  <img src="docs/screenshots/ovnillm-chat.png" width="46%" alt="ovniLLM ローカルチャット" />
  &nbsp;
  <img src="docs/screenshots/ovnillm-models.png" width="46%" alt="ovniLLM GGUF モデルマネージャー" />
</p>
<p align="center">
  <em>左：ovniLLM ローカルチャット、ブラウザエージェント、ギャラリー画像インスペクター。右：翻訳・コード・ビジョン・エージェント・セキュリティ・各ファミリー（Qwen / Gemma / DeepSeek / Nvidia / Unsloth / Jan / Phi）対応の GGUF モデル管理画面。</em>
</p>

### ovniBridge — Android ウォッチブリッジ（ADB 実機スクリーンショット）

<p align="center">
  <img src="docs/screenshots/ovnibridge-apps.png" width="31%" alt="ovniBridge Apps .rpk Manager" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-uptime.png" width="31%" alt="ovniBridge Uptime Monitor" />
  &nbsp;
  <img src="docs/screenshots/ovnibridge-archivos.png" width="31%" alt="ovniBridge File Sender" />
</p>
<p align="center">
  <em>左：Vela .rpk アプリ管理（ovniAPP）。中央：タイムスタンプと 1 ヶ月 / 1 年月別グラフ付き Uptime 監視。右：HD 画像・MP3・ドキュメント（.txt/.html/.json/.csv）送信。</em>
</p>

### ovniAPP — Xiaomi Vela スマートウォッチ（.rpk）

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

<p align="center">
  <img src="docs/screenshots/ovniapp-models.png" width="28%" alt="ovniAPP Models" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-images.png" width="28%" alt="ovniAPP Images" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/ovniapp-mp3.png" width="28%" alt="ovniAPP MP3" />
</p>
<p align="center">
  <em>ovniAPP（432×514）：ウォッチからの GGUF モデル切替、HD 画像ビューアー、クラウン音量対応 MP3 プレーヤー。</em>
</p>


## インストール手順
1. [Releases](../../releases) から **`ovniLLM-v1.0.0.apk`**、**`ovniBridge-v1.0.0.apk`**、**`ovniAPP-v1.0.0.rpk`** をダウンロードします。
2. **Gadgetbridge での初回インストール：** 32 桁の 16 進 **AuthKey** を使って Xiaomi Vela ウォッチを Gadgetbridge とペアリングし、ファイルインストーラーから `ovniAPP-v1.0.0.rpk` をインストールします。
3. **ovniBridge での直接運用：** Gadgetbridge を停止して **ovniBridge** を開き、**Mi Fitness AuthKey を確認** からキーを確認・入力して接続します。

ライセンス：**Apache-2.0**（完全ローカル・プライバシー保護設計）。
