# 真实短信联调及正式运行交接

## 本地真实联调

在项目目录中编辑 `.local/mengwang-canary.env`。文件权限 600，由操作者本机填写，Git 忽略整个目录。

| 配置项 | 填写内容 |
|---|---|
| `INTEGRITY_SMS_USER`、`INTEGRITY_SMS_PASSWORD` | 梦网账号和对应密码或密钥。适配器使用 userid、MD5 和北京时间戳，若厂商交付的是独立 API Key，请先确认账套兼容方式。 |
| `INTEGRITY_SMS_SINGLE_URL`、`INTEGRITY_SMS_BATCH_URL` | 账户实际获批的 HTTPS 完整地址。厂商 PDF 给出标准单发和批发路径及占位主机，实际主机和端口请由杨老师或厂商确认。 |
| `INTEGRITY_SMS_SIGNATURE`、`INTEGRITY_OTP_TEMPLATE` | 获批的【短信签名】、含一个 `{code}` 的验证码正文。邀请正文在活动消息编辑中使用报备版本，公共链接只携带活动标识。 |
| `INTEGRITY_SMS_TEST_RECIPIENTS` | 1 至 20 个明确获准的测试手机号，用英文逗号分隔。 |
| `INTEGRITY_SMS_ACCEPTANCE_INVITE_ENABLED` | 仅本机登录联调实例。明确授权后设为 true，可通过正常活动页面向测试名单发送正式邀请。 |
| `INTEGRITY_SMS_ENCODING`、`INTEGRITY_SMS_SERVICE`、`INTEGRITY_SMS_EXTENSION` | 默认 UTF-8，其余按账号协议选填。 |
| `INTEGRITY_SMS_LIVE_ENABLED`、`INTEGRITY_SMS_CANARY_INVITE_ENABLED` | 均默认 false。获准真实验证码试发后启用前者，另有单条邀请授权后才启用后者。 |

执行 `bash scripts/sms-canary.sh --check` 核查配置。获批后可执行 `bash scripts/build-service.sh -Plocal-dev package` 和 `bash scripts/sms-canary.sh --start-empty`，管理端监听本机 4242。该脚本每次使用新的独立临时 MySQL 库，退出会清理该库。启用业务层匿名答卷后可通过管理端发布本机活动，启动不会自动创建活动或发送短信。联调未启用回执主动拉取、真实邮件或群发。

已有、仍在开放时间内的联调活动可以通过 H5 核验验证码。短信试发仍要求指定的授权号码及试发开关。供应商受理待确认送达，发送记录仅在获取送达回执后计为已送达。运输结果未知时先核对，避免重复发送。跨设备访问需经批准的 HTTPS 测试入口。

## 管理端初始账号

本机新建账号时执行 `(umask 077; htpasswd -cB -C 12 .local/admin.htpasswd operator)`，按提示输入初始密码。已有账号文件可去掉 `-c` 添加账号。登录入口为 `http://127.0.0.1:4242/login`。修改密码后需重新登录，旧会话失效。生产账号文件可由 root 管理并以受限权限供应用读取，密码变更的 BCrypt 摘要保存于数据库。

## 本机邀请验收

将经明确授权的号码加入本机短信配置的测试名单并开启验收邀请，重启后在活动名单只导入获准对象。发布活动，在「消息发送」核对发送预览后再确认真实发送。名单外或未获授权的号码会导致所选批次被拒绝；已有任务在派送时重新检查授权。本机生成的回环链接需在运行系统的设备上打开。另一台设备访问需要经批准的可达 HTTPS 问卷地址及网络配置，无须为了联调先部署正式生产服务器。

## 三种运行方式

- 开发测试保留现有 Mock 启动方式，仅在隔离开发库使用。
- 本地真实联调使用以上脚本，以真实短信适配器和授权单号码运行。管理页面必须使用账号密码登录。测试与生产使用相同的发送任务和作答流程。
- 正式业务使用默认 Java 制品、生产前端、独立 MySQL 及已批准的 Nginx HTTPS 入口。配置从 `deploy/linux/integrity.env.example` 安装到服务器 `/etc/integrity/runtime.env`，由 root 管理，权限 0600。默认制品排除开发身份、Mock、模拟资格及验证码查看。使用独立正式库，不能将本地联调或合成库作为正式数据源。启用账号鉴权、获批梦网通道且保持未授权群发关闭。批准部署后在 Linux 执行包内的 `activate.sh integrity-修订号`，由 systemd 启动服务。详见同目录部署手册。

## 正式运行与本地验收

正式安装和完整配置见 [正式业务部署](production-deployment.md)。

`INTEGRITY_BALLOTS_ENABLED=true` 启用业务层匿名答卷，要求真实梦网及启用验证码。本机联调仅允许获准号码接收验证码和短信；启用本机验收邀请开关后，可向当前活动中选定的授权对象批量发送。正式邀请另需批准并配置 `INTEGRITY_MESSAGES_FORMAL_ENABLED=true`。公网还需安全评审、权限、HTTPS 和运维配置。详见匿名设计。

获批后端可通过 `INTEGRITY_OTP_ENABLED=true` 及 `INTEGRITY_OTP_ROSTER_ENABLED=true` 使验证码按本次活动名单授权。配置要求真实梦网、非 local profile 且关闭联调模式。生产代理应覆盖 `X-Real-IP`，确认设置后才启用 `INTEGRITY_OTP_TRUST_PROXY=true`。边缘和应用限流均生效，应用按来源分别限制申请及验证，本次活动和手机号仍单独检查发送冷却、小时上限与核验状态。业务要求的非名单错误会透露该号码在当前活动的资格，因此上线评审需确认相应风控。

名单外会返回明确参与资格错误；受控联调时，名单内但未获短信试发许可会得到不同的提示。两种情况都不会创建验证码或发起供应商请求。生产环境启用和发送仍须审批。
