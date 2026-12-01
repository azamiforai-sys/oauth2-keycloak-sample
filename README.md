# OIDC ログイン最小サンプル（Spring Security × Keycloak）

Spring Security と Keycloak で、OpenID Connect のログイン（Authorization Code Grant + PKCE）の挙動だけを確かめる最小サンプルです。

ログインに成功したら、Keycloak から受け取った **ID トークン・アクセストークン・リフレッシュトークンをすぐに破棄** します。アプリに残るのは「ログイン済みであること」と、画面表示用のいくつかのクレーム（`sub`、`preferred_username`、`name`、`email`）だけです。

| 構成要素 | 役割（OAuth2 / OIDC 用語） | ポート |
|---|---|---|
| Keycloak | Authorization Server / OpenID Provider | 8180 |
| `client-app` | Client / Relying Party | 8080 |
| ブラウザ利用者（alice / bob） | Resource Owner / End-User | - |

## 動作環境

- [mise](https://mise.jdx.dev/)（JDK のバージョン管理。`mise.toml` で Temurin 25 = 最新 LTS を指定）
- Docker または containerd + nerdctl（Keycloak 用）

Gradle は同梱の Gradle Wrapper（`./gradlew`）を使うのでインストール不要です。

確認時のバージョン：Spring Boot 4.1.2（Spring Security 7）、Gradle 9.9.1、Keycloak 26.8.2（2026-11 時点）

## Java のセットアップ（clone 後に 1 回）

```bash
# mise 本体のインストール（未導入の場合。公式手順: https://mise.jdx.dev/getting-started.html）
curl https://mise.run | sh
```

```bash
# シェル起動時に mise を有効化（bash の例。zsh なら ~/.zshrc に "zsh"）
echo 'eval "$(~/.local/bin/mise activate bash)"' >> ~/.bashrc && source ~/.bashrc
```

```bash
# リポジトリ直下で実行：mise.toml を信頼し、JDK をインストール
mise trust
mise install
```

```bash
java -version   # Temurin 25 が表示されれば OK（JAVA_HOME も自動設定される）
```

JDK はホスト側（mise）で揃え、Gradle は検証だけを行います。

- `build.gradle.kts` の toolchain で **Java 25 / Eclipse Adoptium（Temurin）** を要求
- `gradle.properties` で JDK の自動検出・自動ダウンロードを無効化

そのため mise 以外の JDK（別バージョンや別ベンダー）で `./gradlew` を実行すると、次のエラーで止まります。

```
Cannot find a Java installation on your machine ... matching: {languageVersion=25, vendor=Eclipse Temurin, ...}. Toolchain auto-provisioning is not enabled.
```

その場合は `mise install` 済みか、シェルで mise が有効か（`which java` が mise 配下を指すか）を確認してください。

テストのみ実行する場合：`./gradlew test --console=plain`

## 起動手順

```bash
# 1. Keycloak を起動（realm・クライアント・ユーザーは自動インポート）
docker compose up -d        # containerd の場合: nerdctl compose up -d
```

```bash
# 2. アプリを起動（別ターミナル）
./gradlew :client-app:bootRun --console=plain
```

アプリは起動時に Keycloak の Discovery エンドポイントへ接続するため、**Keycloak を先に起動**してください。

ブラウザで http://localhost:8080 を開き、「Keycloak でログイン」を押します。ユーザーは alice / alice または bob / bob です。

Keycloak 管理コンソール：http://localhost:8180/admin （admin / admin）

## 期待される結果

1. Keycloak のログイン画面が表示される
2. ログイン後、アプリの画面に「ID トークン：破棄済み」「アクセストークン / リフレッシュトークン：破棄済み」と表示される
3. 画面を再読み込みしてもログイン状態は保たれる（ログイン状態は HTTP セッションで保持）
4. 「ログアウト」を押すと Keycloak のログアウト確認画面が表示され、確定するとアプリに戻る
5. もう一度ログインすると、パスワードの入力を求められる（Keycloak 側のセッションも終了している）

## フロー

```mermaid
sequenceDiagram
    autonumber
    actor U as ブラウザ
    participant C as client-app :8080
    participant K as Keycloak :8180

    U->>C: GET /oauth2/authorization/keycloak
    Note over C: state, nonce, code_verifier を生成しセッションに保存
    C-->>U: 302 Keycloak 認可エンドポイント<br/>(response_type=code, state, nonce, code_challenge)
    U->>K: ログイン画面でユーザー名・パスワード入力
    K-->>U: 302 /login/oauth2/code/keycloak?code=...&state=...
    U->>C: 認可コードを渡す
    C->>K: POST /token（code + code_verifier + client_secret）
    K-->>C: ID トークン / アクセストークン / リフレッシュトークン
    Note over C: ID トークンの署名・iss・aud・exp・nonce を検証してログイン完了
    Note over C: TokenDiscardingAuthenticationSuccessHandler が<br/>トークンをすべて破棄
    C-->>U: 302 /（ログイン済み画面）
```

## トークン破棄の仕組み

Spring Security の OIDC ログインでは、ログイン後に次の 2 か所へトークンが保存されます。成功ハンドラー（`TokenDiscardingAuthenticationSuccessHandler`）で両方を消しています。

| 保存先 | 中身 | 破棄方法 |
|---|---|---|
| `OAuth2AuthorizedClientRepository` | アクセストークン、リフレッシュトークン | `removeAuthorizedClient()` |
| セッション内の認証情報（`OAuth2AuthenticationToken`） | ログインユーザー `OidcUser` と権限 `OidcUserAuthority` が ID トークンを保持 | トークンを持たない `DefaultOAuth2User` と `SimpleGrantedAuthority` に置き換え |

ID トークンを持たないため、ログアウト時に Keycloak へ `id_token_hint` を送れません。そこで `client_id` を送る形の RP-Initiated Logout を `KeycloakLogoutSuccessHandler` で実装しています。`id_token_hint` が無い場合、Keycloak はログアウト確認画面を表示します。

## コードの読みどころ

| ファイル | ポイント |
|---|---|
| [`SecurityConfig.java`](client-app/src/main/java/com/example/client/SecurityConfig.java) | `oauth2Login()`、PKCE 有効化、成功ハンドラー・ログアウトハンドラーの登録 |
| [`TokenDiscardingAuthenticationSuccessHandler.java`](client-app/src/main/java/com/example/client/TokenDiscardingAuthenticationSuccessHandler.java) | ログイン直後のトークン破棄 |
| [`KeycloakLogoutSuccessHandler.java`](client-app/src/main/java/com/example/client/KeycloakLogoutSuccessHandler.java) | `client_id` による Keycloak ログアウト |
| [`HomeController.java`](client-app/src/main/java/com/example/client/HomeController.java) | トークンが残っていないかを画面に表示 |
| [`application.yml`](client-app/src/main/resources/application.yml) | クライアント登録（`issuer-uri` による Discovery） |
| [`TokenDiscardingAuthenticationSuccessHandlerTest.java`](client-app/src/test/java/com/example/client/TokenDiscardingAuthenticationSuccessHandlerTest.java) | Keycloak なしでトークン破棄を確認するテスト |
| [`keycloak/realm-oauth2-sample.json`](keycloak/realm-oauth2-sample.json) | realm、クライアント（web-client）、ユーザー |

## 発展課題

1. `logging.level.org.springframework.security` を `TRACE` にして、リダイレクトとトークン交換の流れをログで追う
2. `SecurityConfig` の `.successHandler(...)` を外し、トークンが「保持している」に変わることを確かめる
3. `TokenDiscardingAuthenticationSuccessHandler` の `KEPT_CLAIMS` を変えて、残すクレームを調整する

## 注意

学習用の設定です。クライアントシークレットや管理者パスワードの直書き、`start-dev`（HTTP / 組み込み DB）は本番では行わないでください。

## 参考

- Spring Security OAuth 2.0 Login: https://docs.spring.io/spring-security/reference/servlet/oauth2/login/index.html
- Spring Security OAuth 2.0 Login（詳細設定・ログアウト）: https://docs.spring.io/spring-security/reference/servlet/oauth2/login/advanced.html
- Keycloak Server Administration Guide: https://www.keycloak.org/docs/latest/server_admin/
- Keycloak を Docker で起動: https://www.keycloak.org/getting-started/getting-started-docker
- mise（Java）: https://mise.jdx.dev/lang/java.html
- Gradle Toolchains: https://docs.gradle.org/current/userguide/toolchains.html
- RFC 6749 (OAuth 2.0): https://www.rfc-editor.org/rfc/rfc6749
- RFC 7636 (PKCE): https://www.rfc-editor.org/rfc/rfc7636
- OpenID Connect Core 1.0: https://openid.net/specs/openid-connect-core-1_0.html
- OpenID Connect RP-Initiated Logout 1.0: https://openid.net/specs/openid-connect-rpinitiated-1_0.html
