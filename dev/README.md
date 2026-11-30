# 本地开发环境

在 VS Code 打开根目录的 `mailuo-workbench.code-workspace`，新建终端，运行 `mvn --version`。工作区会优先使用本目录的 [Maven 入口](mvn.cmd)。在工作区外的 PowerShell 中也可用绝对路径调用该入口。

| 路径 | 用途 |
| --- | --- |
| `mvn.cmd` | 为本次 Maven 进程设置 JDK 和依赖缓存路径，转发命令行参数。 |
| `tools/jdk/` | 本机开发 JDK，包含 `bin/java.exe` 和 `bin/javac.exe`。 |
| `tools/maven/` | 本机 Apache Maven 发行版，入口为 `bin/mvn.cmd`。 |
| `maven/repository/` | 该工程下载的依赖、插件及其元数据。 |
| `maven/settings.xml` | VS Code 的 Java 语言服务和 Maven 面板共用此设置，与终端使用同一依赖仓库。 |

将工作区放在 `E:\mailuo-workbench` 时，Java 扩展会把本项目 JDK 识别为 Java 25。若迁到其他目录，同时修改工作区文件中 Java 运行时、Maven 命令和设置文件的绝对路径，以及 `maven/settings.xml` 中的仓库路径。

从仓库根目录执行以下命令，可让 Maven 打印当前使用的本地仓库。首次运行需要联网取得帮助插件。

```powershell
.\dev\mvn.cmd org.apache.maven.plugins:maven-help-plugin:3.5.1:evaluate "-Dexpression=settings.localRepository" -q -DforceStdout
```

此工作站使用 Microsoft OpenJDK 25.0.5.0.2（Windows x64）和 Apache Maven 3.10.1 运行上述命令。两份工具安装在本目录，仅作用于开发环境。其他机器检出后，将所需发行版解压到表中的工具目录，再打开工作区。工程入口和工作区设置保存在 Git，工具和缓存保留在本机。[Microsoft OpenJDK](https://learn.microsoft.com/java/openjdk/download) · [Apache Maven](https://maven.apache.org/download.cgi)

## 在 WSL 2 运行开发数据库

Windows 负责 VS Code、JDK、Maven、Java 服务和桌面客户端。MongoDB、PostgreSQL 由 WSL 2 内的 Docker Engine 运行；Windows 程序通过回环地址访问。开发机不需要 Windows 版数据库或 Docker Desktop。

在 Windows PowerShell 中，从后端仓库根目录运行：

~~~powershell
.\dev\dev-databases.ps1 start    # 拉取缺少的镜像，等待两个库健康，再验证 Windows 端口
.\dev\dev-databases.ps1 status   # 查看容器、健康状态和绑定端口
.\dev\dev-databases.ps1 stop     # 仅停止本工程两个容器，保留数据
~~~

| 服务 | Windows 连接地址 | 使用范围 |
| --- | --- | --- |
| MongoDB 8.0.38 | `mongodb://127.0.0.1:27027/mailuo_workbench` | Java 当前使用的业务库；如需连接别处，用 `MAILUO_MONGODB_URI` 覆盖。 |
| PostgreSQL 17.12 | `127.0.0.1:5432`，库 `mailuo_workbench`，用户 `mailuo` | Java 已用于管理角色与授权、操作审计、模型路由、人员额度和用量。 |

脚本第一次启动时生成随机 PostgreSQL 密码，只保存在本机被 Git 忽略的 `dev/.env.local`（键 `MAILUO_DEV_PG_PASSWORD`），请与数据备份一起妥善保管。更改该文件不会自动更新已初始化数据库的密码。MongoDB 在本开发组合内未启用认证；两个发布端口仅绑定回环地址，不把该 Compose 用作生产部署。

**本机位置。** 独立发行版名为 `MailuoDev`，其 Linux 磁盘是 `E:\WSL\MailuoDev\ext4.vhdx`。镜像和命名卷均在这块盘的 Linux 文件系统内。卷 `mailuo-dev_mongo-data` 保存 MongoDB 数据，`mailuo-dev_mongo-config` 对应 `/data/configdb`，`mailuo-dev_postgres-data` 保存 PostgreSQL 数据。查看各卷实际路径：

~~~powershell
wsl -d MailuoDev -u root --exec docker volume inspect --format '{{.Name}} {{.Mountpoint}}' mailuo-dev_mongo-data mailuo-dev_postgres-data
~~~

正常停库用 `stop`，再开用 `start`。不要用 `docker compose down -v` 做日常停机：它会删卷。原 Windows 开发 MongoDB 的文件仍在 `data/mongodb/`，新的容器不挂载、不改写该目录；Java 上传的原件仍在其原有原件目录内。与日常 Ubuntu、旧项目数据库分别管理。

**换机器。** 使用启用了 systemd 的 WSL 2 Ubuntu，将磁盘放在有空间的位置；可以使用已有开发发行版，也可以按本机布局在 E 盘独立导入 Ubuntu。以全新 x64 机器、Ubuntu Base 24.04.5 为例：

1. 从 [Canonical 的 Ubuntu Base 发行目录](https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/) 下载 `ubuntu-base-24.04.5-base-amd64.tar.gz`，用 `Get-FileHash` 核对同目录的 `SHA256SUMS`；该版本 amd64 的 SHA-256 是 `e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86`。
2. 在新的空目录导入（已存在的发行版不需要重复）：`wsl --import MailuoDev E:\WSL\MailuoDev <压缩包完整路径> --version 2`。
3. 在该发行版的 root shell 中运行 `apt-get update` 和 `apt-get install -y docker.io docker-compose-v2 systemd-sysv dbus-user-session libpam-systemd ca-certificates iptables kmod`。在 `/etc/wsl.conf` 的 `[boot]` 段设置 `systemd=true`。从 Windows 运行 `wsl --terminate MailuoDev`，然后按上面的工程命令启动。用其他发行版名时向脚本传 `-Distro <名称>`。
4. 首次启动需要能访问 Docker Hub。可用 `dev-databases.ps1 install` 预拉 [compose.yaml](compose.yaml) 固定摘要的官方镜像。本机正常启动不需要重新安装或重新下载。

检查 SQL：`wsl -d MailuoDev -u root --exec docker exec mailuo-dev-postgres-1 psql -U mailuo -d mailuo_workbench -c "select current_database(), current_user;"`。检查 Mongo：`wsl -d MailuoDev -u root --exec docker exec mailuo-dev-mongodb-1 mongosh --quiet --eval "db.adminCommand({ping:1}).ok"`。Windows 端另可使用 Java 或数据库客户端按表中地址连接。

### Java 关系库配置

本机在被 Git 忽略的 `backend/src/main/resources/application.properties` 配置 `mailuo.sql.url`、`mailuo.sql.username`、`mailuo.sql.password` 和 `mailuo.models.master-key`。新开发机可将本机 `.env.local` 的 `MAILUO_DEV_PG_PASSWORD` 填入 `mailuo.sql.password`，或按配置示例提供相应环境变量；Spring Boot 不会自动读取 `.env.local`。模型主密钥为 32 字节随机值的 Base64，需要与数据库一起备份，不能在每次启动时重新生成。

本机开发配置已补全。Java 启动会在 PostgreSQL 事务与迁移锁下初始化基础设施表。复验使用 `verify-infrastructure.ps1`，它另建隔离测试库，包含 Java、Node 与隐藏 Electron 表单回归，并清理本次创建的数据库。
