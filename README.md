# fabric-plugin-apiWhiteList

A Fabric **Minecraft 26.3** server mod that exposes the vanilla whitelist over HTTP so external systems (QQ 机器人、网页、面板等) can add/remove players, including Geyser/Floodgate Bedrock players.

- 接口：`POST/GET /whitelist/add`、`POST/GET /whitelist/remove`
- 认证：8 位 hex `apiKey`（可在 `config/whitelist-api.json` 修改）
- 默认监听：`0.0.0.0:8765`
- 不依赖 Fabric API

## Build

需要 JDK 25（Minecraft 26.3 要求）。

```powershell
$env:JAVA_HOME="<JDK 25 路径>"
.\gradlew build
```

输出：`build/libs/whitelist-api-1.0.0.jar`

## Install

1. 服务端使用 Fabric Loader `>= 0.20.1`，Minecraft `26.3`。
2. 把 jar 放进 `mods/`。
3. 启动后编辑 `config/whitelist-api.json`（首次启动会自动生成并随机一个 key）。
4. 确保 `server.properties` 里 `white-list=true` 才会真正生效。

## Usage

完整请求示例、参数、返回值与错误码见 **[API.md](API.md)**。

```bash
# add Java player
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&name=Steve"

# add Bedrock player (Floodgate prefix "_")
curl "http://127.0.0.1:8765/whitelist/add?key=1a2b3c4d&bedrock=true&name=Notch"

# remove
curl "http://127.0.0.1:8765/whitelist/remove?key=1a2b3c4d&name=Steve"
```

## License

MPL-2.0
