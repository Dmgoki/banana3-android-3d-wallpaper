# banana3-android-3d-wallpaper

[English](README.md) | **日本語**

> **1枚のイラストや写真から、Gemini Nano Banana 3 × Blender 5.x × Android OpenGL ES 3.0 を使って、ジャイロ連動の3Dライブ壁紙＆アニメRPGゲーム画面風ホームランチャーAPKを自動生成する Agent Skill。**

![3Dジャイロライブ壁紙＆ランチャー パイプライン紹介](assets/showcase_promo.png)

![Nano Banana 3 2KネイティブRGBA分解＆深度マップシート](assets/showcase_layers.png)

[maobao-ai/banana3-25d-parallax](https://github.com/maobao-ai/banana3-25d-parallax) の2.5Dパララックス設計を参考に、動画生成にとどまらず**実機Androidでヌルヌル動くリアルタイム3Dアプリ（APK）**まで一気通貫で構築します。

---

## 主な機能

* **Nano Banana 3 (`gemini-nano-banana-3`) 深度解析 & 2KネイティブRGBA分解**
  * `v1beta` Interactions API を最大3並列のレート制限安全バッチで呼び出し、クロマキー不要の**純粋な4チャンネル透過RGBA PNG**と**連続グレースケール3D深度マップ**を2K解像度で抽出。
  * 元画像に描かれたダミーUI・枠線・クレジット文字も背景補完付きで綺麗に除去可能。
* **Blender 5.x ヘッドレス3Dリリーフ＆プロップ自動造形**
  * 深度マップからエッジ補間＆シルエット切り抜き済みの**3Dリリーフメッシュ（OBJ）**を自動生成。傾きに応じた立体視差と**動的フレネル・リムライト**を実現。
  * 作品テーマに合わせた軽量3Dプロップ（回転する天球儀リング、多面体星結晶、斜めスラッシュフレーム等／シーンに応じた立体桜花びらやサンフレア等へのアレンジも容易）を OpenGL Y-up 軸で書き出し、3視点のQAプレビューを自動レンダリング。
* **インストール可能な Android OpenGL ES 3.0 アプリテンプレート**
  * **Android ライブ壁紙 (`WallpaperService`)**: `TYPE_GAME_ROTATION_VECTOR`（ドリフトレス6軸ジャイロ＋加速度フュージョン）＋自動中心補正＋スプリング物理カメラ＋ホーム画面スワイプ視差＋タップ魔法バースト対応。画面消灯時はGPU/センサーを自動停止し省電力動作。
  * **ゲーム画面風ロビー＆ホームランチャー (`CATEGORY_HOME`)**: 時計・バッテリー連動ゲージ・リアルタイムジャイロ座標・タイプライター会話ウィンドウ・検索付き全アプリドロワー・1タップ壁紙設定＆ランチャー設定・HUD非表示の純粋3D鑑賞モード・リアルタイム3D調整パネルを搭載。
  * **アプリ内 Nano Banana 3 スタジオ**: 端末ギャラリーの別画像をスマホ単体で3D壁紙化可能（APIキーは端末内保存のみでソースへ一切ハードコードしません）。

---

## インストール方法

### Antigravity グローバル登録（推奨）

**Windows (PowerShell):**
```powershell
git clone https://github.com/Dmgoki/banana3-android-3d-wallpaper.git "$env:USERPROFILE\.gemini\config\skills\banana3-android-3d-wallpaper"
pip install -r "$env:USERPROFILE\.gemini\config\skills\banana3-android-3d-wallpaper\requirements.txt"
```

**macOS / Linux:**
```bash
git clone https://github.com/Dmgoki/banana3-android-3d-wallpaper.git ~/.gemini/config/skills/banana3-android-3d-wallpaper
pip install -r ~/.gemini/config/skills/banana3-android-3d-wallpaper/requirements.txt
```

---

## 使い方

Antigravity に好きな画像をドラッグ＆ドロップして、以下のように指示するだけです：

```text
banana3-android-3d-wallpaper を使って、この画像をジャイロ対応の3Dゲーム風Android待ち受けアプリにして
```

---

## 動作要件

* **Python 3.10+** (`pip install -r requirements.txt`)
* **Gemini API キー**（`models/gemini-nano-banana-3` が利用可能なもの。実行時は環境変数 `GEMINI_API_KEY` のみで受け渡し）
* **Blender 4.2+ / 5.x**
* **Android SDK (API 35)** & **JDK 17 / 21**
* *(任意)* **FFmpeg**（60fps PC確認用動画生成）、Android Emulator AVD（実機スクリーンショット自動検証）

---

## ライセンス

[MIT](LICENSE)
