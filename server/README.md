# Better CQUPT Go 服务端 (`bettercqupt.flweb.cn`)

服务端使用 Go 1.26 和 SQLite，通过 OIDC 对接「风梨通行证」（`https://account.flweb.cn`）。它负责账号绑定、课表中转、待办同步、好友消息及群聊。默认数据库为 `./data/bettercqupt.db`。

## 接口一览

| 方法与路径 | 说明 |
| --- | --- |
| `GET /healthz` | 健康检查 |
| `GET /api/auth/oidc/login?redirect_uri=...` | 生成 PKCE + state，重定向至 `https://account.flweb.cn` OIDC 授权页 |
| `GET /api/auth/oidc/callback` | 接收上级 OIDC 回调，完成 token 换取与用户落库，签发一次性 `ticket` 回跳 App |
| `POST /api/auth/exchange` | 用一次性 `ticket` 换取 30 天 Bearer Session Token 与用户信息 |
| `POST /api/auth/logout` | 注销当前会话 |
| `GET /api/user/me` | 获取当前登录用户信息（含 `bound`、`studentNo`、`unifyId`） |
| `POST /api/user/bind` | 绑定 10 位学号与 7 位统一认证码 |
| `GET /api/curriculum` | 按当前用户已绑定的学号返回课表 JSON（内置 5 分钟缓存，支持 `?refresh=1`） |
| `GET /api/todos` | 获取当前用户的云端课表待办 |
| `POST /api/todos` | 新建云端课表待办 |
| `DELETE /api/todos/{id}` | 删除云端课表待办 |
| `POST /api/user/profile` | 更改显示名称 |
| `/api/friends`、`/api/blocks`、`/api/free-peers` | 好友申请、屏蔽和空课时查询 |
| `/api/messages`、`/api/groups` | 私聊、临时会话、群聊及成员管理 |
| `/admin`、`/api/admin/*` | 管理后台和管理接口，需配置 `ADMIN_TOKEN` 才能操作 |

Android 登录完成后回跳 `bettercqupt://auth/callback`。

## 运行

1. 在 `https://account.flweb.cn` 注册 OIDC 客户端，将回调地址设为 `https://bettercqupt.flweb.cn/api/auth/oidc/callback`。
2. 参照 [环境变量示例](.env.example)，在 `server/.env` 中填写 OIDC 客户端 ID 和密钥，然后从仓库根目录启动服务。

```bash
cd server
go run ./cmd/server
```
