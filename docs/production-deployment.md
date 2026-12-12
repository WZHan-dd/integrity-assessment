# 正式业务部署

## 两类短信

| 业务 | 触发与资格 | 正文与记录 |
|---|---|---|
| 问卷邀请 | 已发布且未结束的活动，具备发送权限并可读名单的操作员在「消息发送」选择全部或指定对象，预览并确认。收件人由活动名单限定。 | 活动内编辑或复用模板。公共链接为配置的 HTTPS 地址，正文需包含该活动链接。可用变量包括活动名称、调查说明、截止时间、公共问卷链接。批次记录受理、送达、失败及结果未知。 |
| 身份验证 | 用户在开放的 H5 点击「获取验证码」；活动状态、手机号格式、活动名单、是否已完成和发送频率由后端校验。链接如何获得与参与资格无关。 | 独立的 `INTEGRITY_OTP_TEMPLATE`，只支持一个动态 `{code}`。有效期由活动字段 `otpMinutes` 控制，默认 5 分钟。模板可写固定分钟数，但必须与活动时限一致。核验挑战和发送状态独立于邀请批次，当前无正式端逐条查阅验证码发送或运营商回执的页面。 |

## 服务器与配置

使用 Linux、JDK 17、systemd、MySQL 8.4 和 Nginx。管理端和 H5 使用不同 HTTPS 主机名。管理端仅从批准的私网/VPN 访问。Java 监听回环的 4181，数据库端口只供获批网络访问。公网只开放 H5、公开活动信息、OTP 和答卷提交。内部健康探针只在本机使用。

| 配置 | 设置 |
|---|---|
| 实例及数据库 | `SPRING_PROFILES_ACTIVE=independent`；`INTEGRITY_API_PORT=4181`；填写 `INTEGRITY_DB_URL`、`INTEGRITY_DB_USER`、`INTEGRITY_DB_PASSWORD`；建议单独设置 `SPRING_FLYWAY_USER`、`SPRING_FLYWAY_PASSWORD`。 |
| 管理端 | `INTEGRITY_STANDALONE_ENABLED=true`，填写准确的 `INTEGRITY_STANDALONE_ORIGIN`、`INTEGRITY_STANDALONE_HTPASSWD`、`INTEGRITY_STANDALONE_TENANT`。保留安全 Cookie 默认值。 |
| H5 | `INTEGRITY_PUBLIC_ORIGIN` 填独立公网 HTTPS Origin。按样例配置代理覆盖 `X-Real-IP` 后使用 `INTEGRITY_OTP_TRUST_PROXY=true`。 |
| 梦网 | `INTEGRITY_SMS_MODE=mengwang`；填写 `INTEGRITY_SMS_SINGLE_URL`、`INTEGRITY_SMS_BATCH_URL`、`INTEGRITY_SMS_USER`、`INTEGRITY_SMS_PASSWORD`、`INTEGRITY_SMS_SIGNATURE`。按账套确认 `INTEGRITY_SMS_ENCODING`、`INTEGRITY_SMS_SERVICE`、`INTEGRITY_SMS_EXTENSION` 及速率、批量大小、超时。 |
| 获批后启用 | `INTEGRITY_OTP_ENABLED=true`、`INTEGRITY_OTP_ROSTER_ENABLED=true`、`INTEGRITY_BALLOTS_ENABLED=true`、`INTEGRITY_MESSAGES_FORMAL_ENABLED=true`、`INTEGRITY_MESSAGES_WORKER_ENABLED=true`。填写 `INTEGRITY_OTP_KEY`（本机用 `openssl rand -hex 32` 生成后经密钥流程保存）及报备的 `INTEGRITY_OTP_TEMPLATE`。正式邀请和名单 OTP 不使用 `INTEGRITY_SMS_TEST_RECIPIENTS`，可留空。 |
| 回执及邮件 | 独享回执队列获批后填写 `INTEGRITY_SMS_REPORT_URL` 及 `INTEGRITY_SMS_PULL_REPORTS=true`。无回执时，厂商受理记录为待确认。邮件未配置时保持 `INTEGRITY_EMAIL_MODE=off`。 |

需提供服务器和数据库位置、两个域名及证书、管理 VPN 网段、DNS、经批准的账号认证和结果权限、生产梦网两个发送端点及账套、签名和报备正文、出口 IPv4 绑定或豁免确认、限额、可选独享回执权限。敏感信息经公司密钥渠道交付。业务层匿名的关联推断风险按本包内《匿名设计》评审。

## 安装、启动与数据保护

1. 校验压缩包的 SHA-256，核对包内 VERSION，将整个版本目录解包到 /opt/integrity/releases。创建无登录权限的 integrity 服务用户，并确保 Nginx 可读取前端静态文件。
2. 参照 database.sql.example 用 DBA 流程创建数据库及账号。以 root 安装环境文件为 0600。用 `htpasswd -cB -C 12 /etc/integrity/admin.htpasswd operator` 交互配置初始账户，已存在的账号文件省略 -c。文件可用 root:integrity、0640，供应用读取。
3. 安装包内 integrity.service，执行 `systemctl daemon-reload`，运行 `bash activate.sh integrity-修订号`，检查 readiness 后启用开机启动。配置域名、证书、VPN 白名单及 Nginx，执行 `nginx -t` 后重载。验收管理端从公网不可访问、H5 可访问及两个域名的证书链。上线前保持真实发送与公开验证码关闭，直到相应授权齐备。
4. Flyway 随应用启动迁移。升级前暂停写入并运行 `bash backup.sh 客户端选项文件 库名 备份.sql.gz`。将加密备份放在批准位置。用 `bash restore.sh 客户端选项文件 空数据库 备份.sql.gz --confirm-empty-target` 演练恢复。恢复后先关真实通道和发送工作器，核对备份时间之后的发送记录，再恢复发送，防止备份中的待发送任务重复发出。回滚应用需先确认数据库兼容。
5. 获批窗口内使用授权对象走一遍登录、发布、邀请、H5 核验、作答、统计和导出。梦网受理、运营商送达和成功提交分别记录。
