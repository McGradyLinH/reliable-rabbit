# RabbitMQ 可靠消息示例

Spring Boot 3.5、Java 21、Maven。生产者和消费者放在同一应用，便于观察。目标是至少一次投递和幂等写入，允许重复投递。

## CI/CD：先不买服务器

先在 GitHub 创建空的私有仓库，开启 Actions，确保组织策略允许工作流写入 Packages。项目根目录有其他文档，首次推送建议只暂存项目文件，在 PowerShell 执行：

```powershell
git init -b main
git add .github/workflows/delivery.yml .gitignore .dockerignore Dockerfile compose.yaml compose.prod.yaml deploy.sh pom.xml README.md src
git diff --cached --name-only
```

确认列表不含私密文件后执行以下命令，替换 OWNER 和 REPO。已有 Git 仓库时跳过初始化，使用已有远端。

```powershell
git commit -m 'Add reliable RabbitMQ demo and delivery pipeline'
git remote add origin https://github.com/OWNER/REPO.git
git push -u origin main
```

在 Actions > Delivery 查看结果。PR、develop 和 main 会运行 Maven 测试、构建镜像，在临时容器中启动 Redis 和 RabbitMQ 并验证消息发出且被消费。只有 main 的推送或手动运行会将测试过的镜像发布到 `ghcr.io/owner/repo:<提交SHA>`。使用内置 GITHUB_TOKEN，不用配置个人令牌。私有仓库注意 Actions 和 Packages 用量。没有服务器时不要勾选 deploy。

## 有服务器后

1. 单机演示建议 Ubuntu 24.04 LTS x86_64、2 核 4 GB 内存、40 GB SSD。需能访问 GitHub Actions、GHCR 和 Docker Hub。安装 Docker Engine、Compose v2.24+、Git、Bash、curl。无需安装 JDK 或 Maven。定期清理旧镜像，保留上个版本和数据卷。
2. 仅对可信私有仓库使用专用服务器。在 Settings > Actions > Runners > New self-hosted runner 选择 Linux x64，按页面指引安装为服务，额外添加标签 `rabbit-production`。Runner 账户需要 Docker 权限，等同主机高权限。限制仓库写入权限、保护 main 和工作流文件，不让不可信代码在该 Runner 上运行。
3. Settings > Environments 创建 `production`，限制部署分支为 main，套餐支持时启用人工审批。添加环境 Secret `RABBIT_PASSWORD`，使用随机强密码。若套餐不支持环境 Secret，可在受信任私有仓库设置同名 Actions Secret。密码在 RabbitMQ 数据卷首次初始化时生效，换密需同步修改已有账户。
4. Actions > Delivery > Run workflow，选择 main 并勾选 deploy。Runner 按镜像摘要拉取，启动依赖并更新应用。服务器执行 `curl -fsS http://127.0.0.1:8080/actuator/health` 应返回 UP。服务默认仅监听本机，可用 `ssh -L 8080:127.0.0.1:8080 user@server` 访问。限制 SSH 来源，无需公开任何应用或中间件端口。
5. 单实例更新有短暂停机。应用启动或健康检查失败时，脚本尝试恢复更新前正在运行的旧镜像并标记部署失败。首次部署无旧版本；回滚不恢复数据库、配置或中间件。部署前备份消息数据，勿执行 `down -v`。此配置适合学习和可信环境，不提供高可用或公网接口鉴权。

## 启动

使用本机 RabbitMQ 4.2 和 Redis 7.4，或安装 Docker 后在项目根目录运行 `docker compose up -d` 同时启动两者。Redis 默认地址为 `redis://localhost:6379`，可用 `SPRING_DATA_REDIS_URL` 修改。RabbitMQ 默认连接 localhost:5672，管理台 http://localhost:15672，开发账号 guest / guest。其他环境通过 SPRING_RABBITMQ_HOST、SPRING_RABBITMQ_USERNAME、SPRING_RABBITMQ_PASSWORD 设置。

```powershell
$env:JAVA_HOME = 'E:\Program Files\Java\jdk-21'
mvn -version
mvn test
mvn spring-boot:run
```

在另一个 PowerShell 窗口提交消息，稍后查询：

```powershell
$url = 'http://localhost:8080/messages'
$message = Invoke-RestMethod $url -Method Post -ContentType 'text/plain; charset=utf-8' -Body 'hello rabbit'
Invoke-RestMethod "$url/$($message.id)"
```

HTTP 202 表示发件箱已提交。`attempts` 是已记录的发布尝试次数，`sent` 表示已收到发布确认且消息未退回，`received` 表示消费业务已提交。三者异步更新，最终应看到两个 true。

## 可靠性验证

1. 执行 `docker compose stop rabbitmq`，重新 POST 并查询。消息留在文件数据库 data 中，sent 为 false。可以在同一目录重启应用，再执行 `docker compose start rabbitmq`，重复 GET 验证自动补发。失败退避从 1 秒增长到最多 64 秒。
2. 在管理台向 demo.events 交换机发布消息，路由键 message.created，属性 message_id 填已消费的 UUID。重复消息会被确认，但不会重复写入 received。自动化测试也检查了原记录未被覆盖。
3. 用相同路由键发布一条没有 message_id 的测试消息。消费者拒绝并重新入队，超过仲裁队列的投递限制后转入 demo.dead。检查死信并修复原因后人工重放，有效消息应保留原 ID。死信不代表业务成功，需监控和处理。

## 关键边界

- MessageStore.enqueue 先写 outbox。接入订单等业务时，业务变更和发件箱写入必须共用本地事务。每次 POST 会生成新 ID，客户端重复提交需要另设业务幂等键。
- OutboxPublisher 使用持久消息、mandatory、Return 和 Confirm。仅 ACK 不够，无法路由也可能 ACK。超时、退回、NACK、断线都会保留待发记录。确认后更新数据库前崩溃会重发同一 ID。
- RabbitConfig 声明持久交换机和仲裁队列，启用至少一次死信转发。单节点和本地 H2 不能抵御磁盘丢失；生产环境需要多节点仲裁、可靠数据库、积压告警及数据保留策略。
- InboxConsumer 在 MessageStore.consume 的事务提交后才手动 ACK。提交后 ACK 前断线会重投，received 主键防止重复写入。实际业务写入和去重记录要在同一事务，外部调用需要下游支持幂等。
- 本例失败后立即重投，长时间故障可能很快进入死信。生产环境可增加延迟重试。

## Redisson 分布式锁

每轮扫描前，OutboxPublisher 用 `tryLock()` 竞争 `mq:outbox:dispatch`。竞争失败就跳过本轮，成功后由 Redisson 看门狗自动续期，整批发送及状态更新结束后释放。Redis 不可用时不会绕过锁开始扫描，已入库的消息等待恢复后补发。锁失效仍可能导致重复发送，因此保留消费幂等。

默认文件型 H2 仅供单实例演示。多实例需要共享同一个 Redis 和同一份发件箱数据库，不能让多个进程直接打开同一个 H2 文件。可以使用 H2 TCP 服务并将各实例的 `SPRING_DATASOURCE_URL` 指向同一数据库。