# 真实短信联调及正式运行交接

## 本地真实联调

在项目目录中编辑 `.local/mengwang-canary.env`。文件权限 600，由操作者本机填写，Git 忽略整个目录。

| 配置项 | 填写内容 |
|---|---|
| `INTEGRITY_SMS_USER`、`INTEGRITY_SMS_PASSWORD` | 梦网账号和对应密码或密钥。适配器使用 userid、MD5 和北京时间戳，若厂商交付的是独立 API Key，请先确认账套兼容方式。 |
| `INTEGRITY_SMS_SINGLE_URL`、`INTEGRITY_SMS_BATCH_URL` | 账户实际获批的 HTTPS 完整地址。厂商 PDF 给出标准单发和批发路径及占位主机，实际主机和端口请由杨老师或厂商确认。 |
| `INTEGRITY_SMS_SIGNATURE`、`INTEGRITY_OTP_TEMPLATE` | 获批的【短信签名】、含一个 `{code}` 的验证码正文。邀请正文在活动消息编辑中使用报备版本，公共链接只携带活动标识。 |
| `INTEGRITY_SMS_TEST_RECIPIENTS` | 一个明确获准的测试手机号。 |
| `INTEGRITY_SMS_ENCODING`、`INTEGRITY_SMS_SERVICE`、`INTEGRITY_SMS_EXTENSION` | 默认 UTF-8，其余按账号协议选填。 |
| `INTEGRITY_SMS_LIVE_ENABLED`、`INTEGRITY_SMS_CANARY_INVITE_ENABLED` | 均默认 false。获准真实验证码试发后启用前者，另有单条邀请授权后才启用后者。 |

执行 `bash scripts/sms-canary.sh --check` 核查语法。完成授权后执行 `bash scripts/build-service.sh -Plocal-dev package` 和 `bash scripts/sms-canary.sh --start`。脚本打印 4242 端口的管理端活动、独立 H5 及脱敏状态地址。每次启动使用独立临时 MySQL 库。初始化不会调用梦网。联调未启用回执主动拉取、真实邮件或群发，也不会自动切换 Mock。

1. 从打印的 H5 输入获准号码，点击一次获取验证码，查看状态地址及终端实收。供应商 ACCEPTED 表示受理。UNKNOWN 应先核对供应商或终端。
2. 在同一 H5 输入实际收到的验证码。验证页面显示号码验证通过，暂不开放答卷。
3. 如果另获单条邀请授权，开启邀请试发开关并重启联调实例。在活动的消息发送中填写获批正文和该测试号码，确认试发。发送明细显示厂商处理状态和脱敏错误。邀请使用脚本生成的本地问卷链接，同一电脑可打开。跨设备或公网链接验收需获批 HTTPS 测试域名及服务器。
4. 联调结束停止脚本，将两个开关恢复 false。临时库随进程清理。

本轮用不可用的保留域名和虚构账套验证了启动、路由、配置状态，以及关闭邀请授权时对单条邀请码和群发的拒绝。未触发任何短信请求。待实际账套地址、密钥、签名、模板、测试号码填写完成并取得试发授权后，才能验证梦网鉴权和终端实收。是否需出口 IP 白名单由账号对接人确认，收到 IP 拒绝时会显示对应原因。

## 三种运行方式

- 开发测试保留现有 Mock 启动方式，仅在隔离开发库使用。
- 本地真实联调使用以上脚本，以真实短信适配器和授权单号码运行。脚本的开发身份只用于本机回环及独立临时库。
- 正式业务使用默认 Java 制品、生产前端、独立 MySQL 及已批准的 Nginx HTTPS 入口。配置从 `deploy/linux/integrity.env.example` 安装到服务器 `/etc/integrity/runtime.env`，由 root 管理，权限 0600。默认制品排除开发身份、Mock、模拟资格及验证码查看。使用独立正式库，不能将本地联调或合成库作为正式数据源。启用账号鉴权、获批梦网通道且保持未授权群发关闭。批准部署后在 Linux 执行包内的 `activate.sh integrity-修订号`，由 systemd 启动服务。详见同目录部署手册。

正式业务可管理问卷版本、活动、白名单、时间、发布快照、发送任务、操作记录及归档。后台鉴权与权限检查已具备，独立认证方案仍须由公司批准。尚未批准和实现正式匿名资格签发、匿名答卷接收、正式汇总及授权导出。因此真实短信核验通过后，H5 不进入正式答题。正式上线还需公司安全审批、域名证书、私网管理入口、服务器与 MySQL、备份和监控、实收验收及结果披露规则。禁止把验证码核验、合成答卷测试或平台受理作为正式测评已完成的依据。
