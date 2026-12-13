# Whitelist API

基于 Fabric 的 Minecraft **26.3** 服务端 Mod：通过 HTTP 接口把玩家加入 / 移出原版白名单（`whitelist.json`），支持 Geyser + Floodgate 基岩版玩家（默认前缀 `_`）。

- 构建：Gradle + Fabric Loom（JDK 25）
- 运行依赖：Fabric Loader >= 0.20.1（**不需要** Fabric API）
- 接口风格：`/whitelist/add`、`/whitelist/remove`
- HTTP 监听：默认 `0.0.0.0:8765`（独立端口，不占用游戏端口）

## 构建

```powershell
$env:JAVA_HOME="<JDK 25 路径>"
.\gradlew build
```

产物：`build/libs/whitelist-api-1.0.0.jar`，放入服务端 `mods/` 目录。

## 配置

首次启动会在 `config/whitelist-api.json` 生成配置。`apiKey` 必须是 **8 位十六进制**，不合法时会自动重新生成并在日志中输出。

```json
{
  "apiKey": "1a2b3c4d",
  "bindAddress": "0.0.0.0",
  "port": 8765,
  "bedrockPrefix": "_",
  "bedrockReplaceSpaces": true,
  "bedrockXuidApi": "https://api.geysermc.org",
  "bedrockLookupTimeoutMs": 8000
}
```

| 字段 | 说明 |
| --- | --- |
| `apiKey` | 请求密钥，8 位 hex，区分大小写 |
| `bindAddress` / `port` | HTTP 监听地址和端口 |
| `bedrockPrefix` | Floodgate 的玩家名前缀，默认 `_` |
| `bedrockReplaceSpaces` | 基岩版 ID 中的空格是否替换为 `_`（与 Floodgate 行为一致） |
| `bedrockXuidApi` | 把基岩版 ID 解析为 XUID 的 API 地址（Floodgate 的 UUID 为 `00000000-0000-0000-xxxx-xxxxxxxxxxxx`） |
| `bedrockLookupTimeoutMs` | XUID 解析超时时间 |

修改配置后需要重启服务端。

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` / `POST` | `/whitelist/add` | 添加玩家 |
| `GET` / `POST` | `/whitelist/remove` | 移除玩家 |

### 认证

密钥可放在两处，二选一：

- 查询参数：`?key=1a2b3c4d`
- 请求头：`X-Api-Key: 1a2b3c4d`

### 参数

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `name` | 是 | 玩家名。基岩版可传 Gamertag（如 `Notch`）或带前缀的名字（如 `_Notch`） |
| `key` | 是 | 密钥（或使用 `X-Api-Key` 请求头） |
| `bedrock` | 否 | `true` 表示基岩版玩家；不传时，名字以 `_` 开头也会自动按基岩版处理 |
| `uuid` | 否 | 32 或 36 位 UUID，传了就直接使用，不再查询 Mojang / Geyser API |

POST 时参数可放在 JSON body（`Content-Type: application/json`）或表单 body（`application/x-www-form-urlencoded`）中，也可以继续放在 URL 查询串里。

---

## 请求示例

以下示例假设：`apiKey = 1a2b3c4d`，监听 `127.0.0.1:8765`。

### 1. 添加 Java 玩家（GET）

```bash
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&name=Steve"
```

```json
{
  "action": "add",
  "requestedName": "Steve",
  "bedrock": false,
  "success": true,
  "name": "Steve",
  "uuid": "8667ba71-b85a-4004-af54-457a9734eed7",
  "alreadyWhitelisted": false,
  "whitelistEnabled": true
}
```

重复添加是幂等的：

```json
{
  "action": "add",
  "requestedName": "Steve",
  "bedrock": false,
  "success": true,
  "name": "Steve",
  "uuid": "8667ba71-b85a-4004-af54-457a9734eed7",
  "alreadyWhitelisted": true,
  "whitelistEnabled": true
}
```

### 2. 添加基岩版玩家（Floodgate 前缀 `_`）

```bash
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&bedrock=true&name=Notch"
```

实际写入白名单的名字为 `_Notch`，UUID 为 Floodgate 使用的 XUID UUID：

```json
{
  "action": "add",
  "requestedName": "Notch",
  "bedrock": true,
  "gamertag": "Notch",
  "success": true,
  "name": "_Notch",
  "uuid": "00000000-0000-0000-0009-01fb54b26482",
  "alreadyWhitelisted": false,
  "whitelistEnabled": true
}
```

带前缀的名字效果相同：

```bash
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&name=_Notch"
```

Gamertag 含空格时（`bedrockReplaceSpaces=true`）：`Major Nelson` 会写成 `_Major_Nelson`。

如果 Geyser 公共 API 查不到该 Gamertag（玩家从未加入过），可以：
- 让玩家先进入一次服务器后再添加；或
- 直接传 Floodgate UUID：`/whitelist/add?...&name=Notch&bedrock=true&uuid=00000000-0000-0000-xxxx-xxxxxxxxxxxx`

### 3. 直接指定 UUID 添加

```bash
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&name=SomePlayer&uuid=0123456789abcdef0123456789abcdef"
```

### 4. 移除玩家（GET）

按名字移除（不区分大小写）：

```bash
curl "http://127.0.0.1:8765/whitelist/remove?key=1a2b3c4d&name=Steve"
```

基岩版可以用不带 `_` 的 Gamertag，也可以带前缀：

```bash
curl "http://127.0.0.1:8765/whitelist/remove?key=1a2b3c4d&name=Notch"
curl "http://127.0.0.1:8765/whitelist/remove?key=1a2b3c4d&name=_Notch"
```

```json
{
  "action": "remove",
  "requestedName": "Notch",
  "bedrock": false,
  "success": true,
  "removed": 1,
  "removedEntries": [
    { "name": "_Notch", "uuid": "00000000-0000-0000-0009-01fb54b26482" }
  ],
  "whitelistEnabled": true
}
```

### 5. POST JSON + 请求头认证

```bash
curl -X POST "http://127.0.0.1:8765/whitelist/add" \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: 1a2b3c4d" \
  -d '{"name":"Steve","bedrock":false}'
```

基岩版：

```bash
curl -X POST "http://127.0.0.1:8765/whitelist/remove" \
  -H "Content-Type: application/json" \
  -H "X-Api-Key: 1a2b3c4d" \
  -d '{"name":"_Notch"}'
```

### 6. POST 表单

```bash
curl -X POST "http://127.0.0.1:8765/whitelist/add" \
  -H "X-Api-Key: 1a2b3c4d" \
  -d "name=Steve"
```

---

## 错误响应

```json
{
  "success": false,
  "error": "unauthorized",
  "message": "Missing or invalid API key"
}
```

| HTTP | error | 说明 |
| --- | --- | --- |
| 400 | `missing_name` / `invalid_name` | 名字缺失或不合法 |
| 400 | `invalid_uuid` | UUID 格式错误 |
| 400 | `invalid_bedrock` | `bedrock` 不是 true/false |
| 400 | `invalid_json` | POST body 不是合法 JSON 对象 |
| 401 | `unauthorized` | 密钥缺失或错误 |
| 404 | `not_whitelisted` | 移除时玩家不在白名单 |
| 405 | `method_not_allowed` | 只支持 GET / POST |
| 415 | `unsupported_media_type` | POST body 类型不支持 |
| 422 | `unknown_player` | Java 玩家无法解析（在线模式且查询失败） |
| 422 | `bedrock_player_unknown` | 基岩版 Gamertag 无法解析，请传 `uuid` 或让玩家先加入一次 |
| 502 | `xuid_lookup_failed` | 访问 XUID API 失败 |
| 503 | `server_unavailable` / `server_busy` / `xuid_lookup_interrupted` | 服务端未启动、处理超时或 XUID 查询被中断 |

## 行为说明

- 写入白名单后会立即保存到服务端工作目录的 `whitelist.json`。
- 移除玩家时会调用原版逻辑，在 `enforce-whitelist=true` 时把在线的被移除玩家踢下线。
- 接口只修改白名单，**不会自动开启白名单**。请确保 `server.properties` 中 `white-list=true`（响应里的 `whitelistEnabled` 表示当前是否启用）。
- Java 玩家：
  - 离线模式（`online-mode=false`）：使用 `OfflinePlayer:<name>` 生成 UUID，与登录逻辑完全一致；
  - 在线模式（`online-mode=true`）：通过服务端的 Mojang 档案缓存查询真实 UUID。
- 基岩版玩家：Floodgate 的 UUID 规则为 `new UUID(0, xuid)`，本 Mod 通过 `https://api.geysermc.org/v2/xbox/xuid/<gamertag>` 查询 XUID；因此允许添加从未进入过服务器的基岩版玩家（只要 API 能查到）。
- 接口只能操作白名单本身，无法绕过服务器/代理（如 Velocity）上的其它权限或白名单插件。

## 安全建议

- 8 位 hex 密钥只有 32 位熵，属于需求约定的弱密钥。建议：
  - 将 `bindAddress` 设为 `127.0.0.1`，通过 Nginx / frp / 内网反向代理访问；或在防火墙中只放行可信 IP；
  - 不要直接把 8765 端口暴露到公网。
- 密钥以明文保存在 `config/whitelist-api.json`，请限制该文件的访问权限。
