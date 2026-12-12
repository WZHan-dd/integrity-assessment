# 问卷真实业务切片

> 历史记录，当前匿名作答及启用条件以 [业务层匿名设计](anonymous-design.md) 和 [运行交接](real-service-cutover.md) 为准。

## 运行

首次在项目目录执行 `npm ci`，然后执行 `npm run dev:all`。启动器初始化或复用项目私有 MySQL、编译本地 Spring Boot 包，再启动前端和 API。

| 服务 | 本地入口 |
|---|---|
| 管理端 | http://127.0.0.1:4173/ |
| 健康检查 | http://127.0.0.1:4181/internal/health/live |
| 问卷 API | http://127.0.0.1:4181/admin-api/integrity/questionnaires |
| MySQL | 127.0.0.1:43306，数据库 `integrity_dev`，数据在项目 `.local/mysql` |

MySQL 可用 `bash scripts/local-db.sh` 单独启动。首次初始化仅写入本项目忽略的 `.local`。Flyway 在后端启动时执行 V1、V2。单独启动后端前可执行 `bash scripts/build-service.sh -Plocal-dev package`，随后 `npm run dev:backend`。用 `bash scripts/run-web.sh` 启动带开发身份的本地代理。MySQL 生命周期独立于前后端，停库可用本机安装目录的 `mysqladmin --defaults-file="$PWD/.local/mysql-admin.cnf" shutdown`。数据库和凭证目录均不纳入 Git。

## API 与数据

问卷保存使用 `questionnaire` 维护当前版本和软删除状态，`questionnaire_version` 按租户、问卷、版本保持不可变的 JSON 定义。题型、选项标识、条件规则及原始识别来源一起形成版本。未来活动可引用已保存版本作为快照基础。现有活动快照仍是演示数据，尚无正式活动关联表。删除在数据库保留版本行，业务 API 不再返回已删除问卷。编辑与删除携带版本，冲突返回 409。复制产生新的问卷 ID 和独立的初始版本。

| 方法与路径（相对于问卷集合） | 权限 |
|---|---|
| GET、GET /{id}、GET /{id}/versions | `integrity:questionnaire:read` |
| POST /validate | `integrity:questionnaire:read` |
| POST、PUT /{id}、POST /{id}/copy | `integrity:questionnaire:write` |
| DELETE /{id}?version={n} | `integrity:questionnaire:delete` |

列表参数为 `pageNo` 和 `pageSize`。写入和检查由服务端校验结构、题型、选项、ID、引用顺序、条件可满足性和冲突。错误以 HTTP 状态及 `code/msg/data.field` 表达，设计器据字段定位。完整问卷检查还在前端检查可达性等编辑问题，正式作答后端规则计算仍待后续批次。前端只通过 HTTP 取问卷，旧 LocalStorage 问卷库不自动迁移，原始旧数据保留以备核对。

## 权限和适配边界

管理端直接进入业务工作台。默认后端构建缺少本地身份类，部署前须装配正式 `IdentityAdapter`。开发类只进入独立的 `local-dev` 构建目录和带本地标识的 JAR，运行还要求唯一 `local` profile、回环和独立随机凭证。Vite 仅在开发服务的同源代理中加身份凭证，浏览器脚本不持有它。后端从认证主体得到租户和权限。访问应用时使用上表的 127.0.0.1 地址，避免代理来源匹配失败。

实时功能为问卷列表、详情、版本、创建、编辑、检查、复制及删除。活动、名单、邀请、邮件、OTP、匿名回收和统计仍通过本地演示模式呈现，正式前端构建只开放问卷库。匿名专项待评审，未建立身份或答卷表。

输入文件提取位于 `extract-material.ts`，确定性规则及可替换的模型契约位于 `recognition.ts`，结构校验后由 `questionnaire-api.ts` 写入业务版本。自然语言入口是合成示例，扫描 PDF 需要 OCR 或文字版。真实 AI 适配仍需批准的模型端点与协议、结构化输出配置、项目服务账号或 TokenHub 权限、材料数据边界、凭据保管、超时和审计策略。短信与邮件当前共享明确标记的本地邀请模拟器，正式适配通过业务后端由经批准服务承担。验证码与匿名提交保持评审边界。

## 环境与人工处理

| 项目 | 实际核查与最小处理 |
|---|---|
| JDK | `/usr/libexec/java_home -V` 可见 Temurin 17.0.20。Maven 未指定 JAVA_HOME 时使用 Homebrew 26.0.1。项目本地构建脚本默认选已安装的 JDK 17。平台要求改用 25 时，请安装公司批准的发行版，再执行 `export JAVA_HOME="$(/usr/libexec/java_home -v 25)"` 并用 `mvn -v` 复核。 |
| Maven 与公司制品 | Maven 3.9.16，已从 Maven Central 构建公开 Spring Boot 4.1.1、Flyway 和 MySQL JDBC。Aicode 私有制品仍需获批 Nexus 地址、坐标和账号。取得后在个人 Maven settings 配置仓库及匹配的 server ID，凭据放入批准的安全配置，使用同一个 JDK 试跑依赖解析。 |
| 前端 | Node 22.22.2、pnpm 11.22.0 已安装。当前仓库依赖锁为 npm，执行 `npm ci`。平台接入确认包管理器版本后再统一迁移。 |
| Docker / Colima | Colima CLI 可用，`colima status` 报告未运行。当前工具环境不能访问已有 socket，文件归本机用户、权限为 0600。当前切片使用原生 MySQL。未来需要容器时，在获准终端执行 `colima start`、`docker context use colima`、`docker info`。如仍拒绝，请通过设备管理员核对终端或自动化进程的授权，避免放宽 socket 权限。 |
| 数据库 | Homebrew MySQL 8.4.11 已验证，在项目私有数据目录运行。生产版本待定。需要在获批版本验证 JSON、字符集与排序规则、DDL、索引、锁语义与迁移回滚。隔离测试库与生产账号治理仍须平台确认。 |

## 验证

`npm run test:api` 实测 HTTP CRUD、版本冲突、非法题型及逻辑、401、403 与开发代理跨域请求拒绝。`npm run test:migrations` 用独立临时 MySQL schema 验证空库 V1，再升级至 V2 并保留原记录。浏览器回归为 `bash tests/browser-questionnaires.sh create 44661`，重启前端和 API 后执行 `bash tests/browser-questionnaires.sh after-restart 44661`。编号可替换为本次演练的唯一数字。

参考 [Spring Boot 4.0 构建与 starter 文档](https://docs.spring.io/spring-boot/4.0/reference/using/build-systems.html) 和本地 [Aicode 服务模板](/Users/clovia/ai/aicode-cloud-main/aicode-kit/templates/service/README.md)。
