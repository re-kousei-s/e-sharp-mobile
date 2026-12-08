# E# カメラ（Android）

出入口に固定したスマホから、人を数えるサーバーへ映像を送るアプリ。Kotlin + Jetpack Compose。

## ビルド

### 必要なもの

| | 版 |
|---|---|
| Android Studio | 2026.2 で確認 |
| JDK | 17 以上（Android Studio 同梱の JDK 25 で確認） |
| Android SDK Platform | 37 |
| 実機 | Android 8.0（API 26）以上、背面カメラあり。Pixel 6（Android 17）で確認 |

Gradle 9.6.0（同梱の `gradlew` が取得する）、Android Gradle Plugin 9.5.3、Kotlin 2.4.20、targetSdk 36。ライブラリの版は `app/build.gradle.kts`。

### 準備

プロジェクト直下の `local.properties`（Git に入れない）を用意する。Android Studio で開くと `sdk.dir` は自動で入る。

```properties
sdk.dir=/Users/<ユーザー名>/Library/Android/sdk
# 任意。開発用ビルドで、サーバー URL の初期値にする（なくてもアプリで入力できる）
esharp.serverUrl=https://サーバーのアドレス
```

コマンドで実行するときは、JDK の場所を指定する（macOS の例）。

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
```

### ビルドの種類

| 種類 | コマンド | 用途 | 最適化 | http | 自己署名の証明書 |
|---|---|---|---|---|---|
| `debug` | `./gradlew assembleDebug` | 開発 | なし | 可 | 可 |
| `field` | `./gradlew assembleField` | 現地での検証、電池の確認 | あり | 不可 | 可 |
| `release` | `./gradlew assembleRelease` | 配布（署名は未設定） | あり | 不可 | 不可 |

APK は `app/build/outputs/apk/<種類>/` にできる。`debug` と `field` はデバッグ用の鍵で署名する。`debug` は CPU（電池）を余分に使うので、長く動かすときは `field` を入れる。

### 実機に入れる

USB デバッグを有効にしたスマホをつないで実行する。

```bash
./gradlew installField
```

### テストと静的チェック

```bash
./gradlew testDebugUnitTest lintDebug
```

## 画面の向き

端末を選ぶと（送信していない状態で開くと）、まず横画面の映像で向きを合わせ、「送信を開始」を押すと送り始める。送信前の映像はカメラをそのまま表示するのでなめらか（通信なし）。送信中の確認画面は、電池のために 1 秒ごとの画像。

普段は縦画面。「カメラを横画面で確認」を開いている間だけ横画面になる。送る映像は画面の向きに関係なく常に横長（センサーの向き）なので、スマホは三脚に横向きで固定する。

## 使い方

1. 管理画面で端末を追加する
2. アプリでサーバーの URL を入れて、イベント → フロア → 端末を選ぶ
3. カメラと通知を許可し、電池の最適化を外す
4. 三脚に横向きで固定し、狙いを確認してから画面をロックする

観測の開始・終了、fps（15 まで）、カメラの設定、出入りラインは管理画面が決める。

## 電池を節約する仕組み

- 画面を消しても送信は続く。いちばん電池が持つのは、電源ボタンで画面を消すこと
- 観測が始まったとき、または送信中に 30 秒触らないとき、黒い画面に「認識中です」などの状態だけを出す（プレビューは作らない）。誤操作を防ぐため、戻るのはダブルタップだけ。横向きに固定して出すので、文字の向きで上下が分かる
- 送信の fps は管理画面の指示どおり（15fps まで）。低いほど電池が持つ
- 画面が見えていない間は、プレビューの作成と状況の取得（HTTP）を止める
- カメラは送る間だけ動かし、撮るのは 15fps まで。符号化はハードウェア（MediaCodec）
- Wi-Fi の省電力を止めるのは送信中だけ。登録なし・別の接続で切られたときはロックを放す

## サーバー

| 種類 | 接続先 | 備考 |
|---|---|---|
| 本番（e-sharp-docs の OpenAPI） | `/v1/camera/devices`、`/v1/ws/devices/{id}` | H.264 の生の 1 フレーム |
| 技術検証（`debug`・`field` の接続設定で切替） | `/api/floors`、`/ws/{id}` | 撮影時刻ヘッダー付き。JPEG 送信にも対応 |

http と自己署名の証明書を使えるビルドは、上の「ビルドの種類」を参照。

## 構成

| 場所 | 役割 |
|---|---|
| `data/` | API、メッセージの解析、設定の保存 |
| `stream/` | 前面サービス、カメラ、H.264、WebSocket |
| `ui/` | 画面 |

`stream/` は technical-verification の `mobile/` をもとにしている。

## Figma との違い（API 定義・要件に合わせたもの）

- QR での紐付けはなく、一覧から端末を選ぶ
- 出入りラインはスマホでは引けない（表示だけ）
- 観測の終了とパスワードはない。「混雑観測中」の画面は、黒い「認識中です」の画面に置き換えた

## 未対応

- 416×312 での送信（要件 F12。サーバー側の対応が必要）
- 本番 API での時刻ヘッダー（F9）、JPEG（F10）。OpenAPI に定義がない
- 検出枠の表示（`/camera/devices/{id}/result`）
- 端末の認証、正式なアプリ ID、リリース用の署名（要件 §5）
- 10 時間の連続稼働の測定
