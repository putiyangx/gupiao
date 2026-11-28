# A股智策终端

安卓 App 和 Web 管理后台共享一个个人账户。Kotlin/Ktor 服务采集行情、判断提醒并将业务数据保存在服务器的 SQLite 数据库。管理后台的入口是 `/admin`，手机使用 `/api/v1`。

## 用 Docker 启动

需要 Docker Engine 或 Docker Desktop 和 Docker Compose。在仓库根目录创建 `secrets/admin_password.txt`，写入一行至少 12 个字符的初始密码。默认账号为 `admin`。在 Linux 上，可以生成随机密码并限制密钥目录的访问权限。

```sh
install -d -m 700 secrets
openssl rand -hex 24 > secrets/admin_password.txt
chmod 444 secrets/admin_password.txt
docker compose up -d --build
docker compose ps
```

在 Windows 上也可以通过记事本创建同名 UTF-8 文件，再运行相同的 Compose 命令。首次启动会保存加盐的密码摘要。以后重建容器继续使用数据库里的账号，Compose 启动时仍需要这个 secret 文件。服务端密钥和安卓打包用的环境配置分别存放。

在主机浏览器打开 [管理后台](http://localhost:8080/admin)。在“持仓”录入第一笔数据，或先添加自选股。部署默认只向主机的回环地址发布端口。环境配置示例见 [服务部署配置](server.env.example)。自定义时可用 `docker compose --env-file server.env up -d --build`。

### 手机连接

1. 在主机的反向代理上配置受手机信任的 HTTPS 域名，转发到 `127.0.0.1:8080`。例如，主机 Caddy 配置中的站点可以写为下面这样。将示例域名替换成自己的域名，配置 DNS 并开放代理所需端口。
2. 使用 HTTPS 时将部署配置的 `COOKIE_SECURE` 设为 `true`，再运行 Compose 命令。
3. 打开新版 App，输入服务根地址（例如 `https://stocks.example.com`）、与网页相同的账号和密码。调试版安卓模拟器可以用 `http://10.0.2.2:8080` 访问主机上的服务。

```caddyfile
stocks.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

## 日常使用

- **数据管理**。后台可编辑自选、持仓、止盈止损和技术提醒、持仓行业与主题，以及手工简报事件。App 打开、返回前台或刷新后加载服务器数据。离线时可以浏览已经加载的快照。
- **消息中心**。服务器将提醒保存为未读消息。App 首页显示未读数，浏览列表会保留未读状态。点开一条消息会同步该条已读状态。“全部已读”只处理当前快照及更早的消息。测试消息可用于检查手机连接。外部通知通道扩展点为 `NotificationChannel`，首版未配置外部发送服务。
- **任务运维**。在“任务与设备”查看采集来源、缓存回退和任务记录，手动运行提醒检查或刷新简报，也可以撤销某个手机的登录。监控窗口按北京时间计算，沿用项目既有的工作日和时段规则。过期报价可用于查看，判警要求有效的行情时间。数据源出错时，先到这里查看最近成功时间。服务健康检查为 `GET /healthz`，服务日志可用 `docker compose logs -f server` 查看。
- **从旧版升级**。新版从空的服务器业务库开始。登录同一服务器的多个设备共享数据。旧版本机的 Room 记录不会导入，旧定时任务会在升级后的 App 启动时取消。

## 备份与恢复

SQLite 位于命名卷 `terminal_data`。下面的命令运行 SQLite 在线快照并检查完整性，再把快照复制到主机。每次指定新的快照文件名。备份含持仓、账号和登录会话，请保存在私人目录。

```sh
docker compose exec server /opt/terminal/bin/ashare-server backup /tmp/terminal-01.sqlite
docker compose cp server:/tmp/terminal-01.sqlite ./terminal-01.sqlite
```

恢复到**新的 Compose 项目和空数据卷**。下面是 Linux/macOS shell 示例，先把快照放在当前目录。目标库已存在时恢复命令会停止。两个项目需要不同的主机端口，或先停止原服务。

```sh
docker compose -p terminal-restore build server
docker compose -p terminal-restore run --rm --no-deps -v "$PWD/terminal-01.sqlite:/restore/input.sqlite:ro" server restore /restore/input.sqlite
HOST_PORT=8081 docker compose -p terminal-restore up -d
```

打开恢复实例的管理页，用原账号核对持仓、提醒和消息状态。PowerShell 可先设置 `$env:HOST_PORT='8081'` 再启动恢复实例。普通的 `docker compose down` 会保留卷，`down -v` 会删除数据库卷。

## 本地开发

服务端是独立的 Gradle 构建，只需要 JDK 21 和 Gradle 9.3.1。仓库根目录提供安卓构建入口，安卓 SDK 版本见 `app/build.gradle.kts`。

```sh
gradle -p backend test installDist
gradle :app:testDebugUnitTest :app:assembleDebug
```

本地运行可设置 `DB_PATH`、`ADMIN_PASSWORD_FILE`、`PORT` 和 `BIND_HOST`，再执行 `gradle -p backend run`。建议本机调试设置 `BIND_HOST=127.0.0.1`。研究算法在共享 Kotlin 模块中，服务端与 App 的指标、盘前对齐和历史回放使用同一份实现。策略卡沿用项目的示例策略。
