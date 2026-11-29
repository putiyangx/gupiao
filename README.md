# A股智策终端

安卓 App 和 Web 管理后台共享一个个人账户。Kotlin/Ktor 服务采集行情、判断提醒并将业务数据保存在服务器的 SQLite 数据库。管理后台的入口是 `/admin`，手机使用 `/api/v1`。

## 交易教练：把自己的方法逐步记清楚

新增的“交易教练”围绕 **交易前写计划 → 按事实记录成交 → 清仓后复盘 → 回看完整样本** 工作。默认是“模拟练习”，可以明确切换到“实盘记录”，两种模式独立统计。原有行情、自选、持仓快照、提醒和盘前简报继续保留。

1. **交易前**：写下股票、想验证的做法、买入理由与依据、什么情况说明判断错了，以及计划买价、止损参考价、股数和自己的亏损预算。保存后保留原计划；尚未成交的计划可以取消后重建。
2. **成交后**：按实际成交先后录入北京时间、买卖方向、价格、股数和总费用，支持分批买卖。费用没核实就留空，确认没有费用才填 `0`。之后可以补费用；更正或撤销记录会保留原因和历史。
3. **清仓后**：分别评价“赚了还是亏了”与“是否按计划执行”，记下教训和下一次只改的一条规则。成交或费用修改后，需要重新复盘；跨端旧复盘会保留草稿、加载最新记录，明确核对后才能保存新版本。
4. **回看样本**：只将清仓、费用完整、未排除的交易计入净结果。事后补录会标明，不计入事前纪律执行率。分红送转、记录不完整等情况可写明原因并排除统计。

交易教练记录一次从首笔买入到全部卖出的完整过程。“持仓”页仍是手工维护的当前持仓快照，两处暂不自动同步。已有持仓不会被推造成交流水。记录模块不会向券商下单，也不会声称已经验证了实际可成交性。

**看懂统计**：净盈亏是卖出金额减买入金额，再减所有已核实费用；它不是整个账户的收益率。盈利次数占比包括持平样本在分母内。纪律执行率只用事前计划中已判断的“是 / 部分 / 否”记录，“不确定”另列。R 表示本次净盈亏相当于几份原计划风险。标签分组可能含事后补录；少量样本不能证明某种做法长期有效。

原“AI 策略 / AI 简报”现明确标为“规则观察示例”，不展示会被误读成预测准确率的参考分。榜单改用“成交额排行”和“跌幅观察”等与实际数据一致的名称。

后续的流水导入、对账、方法版本、研究证据与 Agent 教练方向见 [交易教练路线图](docs/trading-coach-roadmap.md)。

本阶段的测试范围、浏览器验收和 Android 构建限制见 [验证记录](docs/trading-coach-validation.md)。

网页草稿暂存在当前标签页的登录会话中，模拟与实盘分别保存，退出登录后清除；它不能替代已保存到服务器的记录。Android 使用可恢复的界面状态保留草稿与请求编号。请求未收到确认时，先刷新核对现有记录，原样重试会复用请求编号。已保存的计划、成交、费用修订和复盘存储在服务端 SQLite 中。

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

在主机浏览器打开 [管理后台](http://localhost:8080/admin)，默认进入“交易教练”的模拟练习。可以先建立一份观察计划，也可以通过侧栏查看自选和已有持仓。部署默认只向主机的回环地址发布端口。环境配置示例见 [服务部署配置](server.env.example)。自定义时可用 `docker compose --env-file server.env up -d --build`。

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
- **从旧版升级**。已有服务端数据库会迁移并新增交易教练所需的表，保留持仓、自选、消息、账号和登录会话。升级前先做备份。若从早期仅在手机本地保存数据的版本迁移，旧 Room 记录仍不会自动导入；旧定时任务会在升级后的 App 启动时取消。登录同一服务器的多个设备共享已保存记录。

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
node --test backend/src/test/js/admin.test.cjs
```

本地运行可设置 `DB_PATH`、`ADMIN_PASSWORD_FILE`、`PORT` 和 `BIND_HOST`，再执行 `gradle -p backend run`。建议本机调试设置 `BIND_HOST=127.0.0.1`。研究算法在共享 Kotlin 模块中，服务端与 App 的指标、盘前对齐和历史回放使用同一份实现。策略卡沿用项目的示例策略。
