# 第一批接管稳定化设计

**日期：** 2026-07-26

**分支：** `codex/first-batch-stabilization`

**目标：** 在不扩张产品范围的前提下，修复已确认的上传正确性问题、补齐关键契约测试、统一 SQLite 与生产数据库的约束语义，并把项目文档修正为可供后续开发使用的可信基线。

## 1. 背景与基线

当前仓库包含：

- Android 客户端：Kotlin、Jetpack Compose、Room、WorkManager、OkHttp。
- 服务端：FastAPI、SQLAlchemy 2、Alembic，开发环境默认 SQLite。
- 已实现的核心链路：SAF 目录扫描、文件哈希和幂等键、Room 上传队列、WorkManager 调度、1 MiB 顺序分块、断点恢复、服务端偏移校验、完整 SHA-256 复验和原子落盘。

接管时独立验证结果：

- 服务端：`pytest -q` 为 25 passed。
- Android：使用本机已有 Microsoft JDK 17 和 Android SDK 执行 `gradlew.bat testDebugUnitTest`，共 136 tests、0 failures、0 errors、0 skipped。
- Alembic：当前数据库版本与 head 均为 `0002_create_upload_sessions`；`alembic check` 未发现模型和迁移漂移。

当前产品仍不能完成真实用户闭环：Android 没有服务器配置、设备注册、上传状态或手动触发入口；服务端也没有设备鉴权和资源归属校验。这些属于第二批“设备注册与鉴权闭环”，不在本设计中提前实现。

## 2. 第一批范围

### 2.1 Android 偏移冲突恢复错误

`UploadTaskProcessor` 在分块接口返回偏移冲突后会查询服务端会话状态。当前实现如果该状态查询遇到临时网络错误，会忽略新的异常，转而按原始 HTTP 409 处理，最终把任务标记为永久 `FAILED`。

设计调整：

1. 偏移冲突仍最多协调三次。
2. 查询服务端状态时：
   - 协程取消必须继续向外传播。
   - 可重试的 `UploadApiException` 按新的状态查询异常分类为 `RETRY_WAIT`。
   - `IOException` 按网络错误进入 `RETRY_WAIT`。
   - 非重试协议错误进入 `FAILED`。
3. 重新打开本地内容流失败仍属于本地内容不可访问，进入 `FAILED`，不能被伪装成网络错误。
4. 不扩展服务端状态枚举。当前服务端只返回 `PENDING` 和 `COMPLETED`，客户端白名单与当前契约一致。

### 2.2 SQLite 外键语义

SQLite 默认关闭外键检查，当前 `build_engine()` 没有显式启用，导致本地开发和测试环境可能接受 PostgreSQL 会拒绝的孤立外键。

设计调整：

1. 每个由 `build_engine()` 创建的 SQLite 连接执行 `PRAGMA foreign_keys=ON`。
2. PostgreSQL 和其他数据库引擎不执行 SQLite PRAGMA。
3. 增加测试直接断言 SQLite 连接的 `PRAGMA foreign_keys` 为 `1`。
4. 增加孤立外键写入失败测试，证明约束真实生效，而不是只检查配置值。

### 2.3 服务端关键契约测试

补充以下测试：

- 创建会话后 `GET /api/uploads/{id}` 的成功响应。
- 两个以上分块上传、调用 complete、读取最终 `.bin` 并验证完整字节顺序和 SHA-256。
- `IntegrityError → 查询并恢复并发创建结果` 的确定性分支测试。使用受控的异步会话替身触发分支，不依赖 SQLite 时序制造偶发竞态。
- Alembic 临时数据库升级到 head 后执行自动漂移检查。

第一批不实现跨进程锁。服务端仍明确限定为单进程、单节点部署；多 worker 或多节点需要后续独立设计数据库锁或分布式锁。

### 2.4 Android HTTP 契约与边界测试

使用与现有 OkHttp 主版本匹配的 MockWebServer 测试依赖，验证：

- create-or-resume 的方法、路径、JSON 字段和内容类型。
- get status 的方法和路径。
- chunk PUT 的二进制正文及 `Upload-Offset` 请求头。
- complete 的方法和路径。
- 408、429、5xx、普通 4xx 和无状态码网络错误的重试分类。
- 小于 1 MiB 的最后一块只发送剩余字节，完成后必须调用 complete。
- 偏移冲突后的状态查询遇到临时错误时任务进入重试，而不是永久失败。

测试不得输出真实服务器地址、内容 URI、录音路径或音频内容。

## 3. 文档校正

文档以“事实状态”和“目标愿景”分离为原则：

1. 修订 `android/README.md`：
   - 明确扫描、Room 队列、后台调度和断点上传已经实现。
   - 明确配置入口、设备注册、鉴权、真机适配尚未实现。
   - 增加本地 JDK 17、Android SDK 和验证命令说明，但不写入个人绝对路径。
2. 修订 `docs/PROJECT_STATUS_AND_ROADMAP.md`：
   - 将“基础链路已完成”限定为代码组件层面。
   - 修正内容 URI 声明：错误记录不保存 URI；Room 任务为续传需要持久化 `contentUri`。
   - 记录本轮独立验证结果及其日期。
3. 在 `docs/plans/2026-07-25-mvp-implementation.md` 顶部增加醒目标记，说明它是目标愿景而非当前实现状态。
4. 将独立审计报告原样纳入版本控制；本设计记录对审计意见的修正，不回写或冒充原审计人的结论。
5. 更新服务端 README，明确本地 SQLite、单进程上传锁和验证命令。

## 4. 明确不做的事项

第一批不包含：

- 设备注册、一次性绑定码、Token、管理员认证或上传 owner 校验。
- Android 服务器配置页、任务状态页或手动扫描/上传入口。
- 新增 `UPLOADING`/`IN_PROGRESS` 服务端状态。
- Worker 超过 20 条后的自动续跑、FAILED 保留策略或人工重试 UI。
- 证书固定、正式签名、PostgreSQL 部署、对象存储、Docker 或 CI。
- OPPO A1i / ColorOS 14 真机适配。
- ASR、LLM、Web 管理后台、通话记录或短信采集。

这些能力分别进入后续“设备注册与鉴权闭环”“Android 可操作性”“端到端联调”和 P1/P2 阶段。

## 5. 错误处理原则

- 协程取消永远传播。
- 临时网络、408、429 和 5xx 进入可重试状态。
- 请求契约错误、身份或元数据冲突、本地内容永久不可访问进入失败状态。
- 数据库状态更新返回 false 时不能静默声称任务已完成；本批至少在受影响的新路径中验证状态转换结果。
- 用户可见或持久化错误只保存安全分类，不保存堆栈、原始 URI、私有路径或响应正文。
- 未知数据库状态不静默映射到其他业务状态；后续通过显式迁移或隔离策略处理。

## 6. 文件职责

预计修改：

- `android/app/src/main/java/.../uploadqueue/UploadTaskProcessor.kt`：修复偏移协调异常分类。
- `android/app/src/test/java/.../uploadqueue/UploadTaskProcessorTest.kt`：偏移协调和最后分块回归测试。
- `android/app/src/test/java/.../network/OkHttpResumableUploadApiTest.kt`：HTTP 线协议测试。
- `android/app/build.gradle.kts`：增加仅测试使用的 MockWebServer 依赖。
- `server/app/database.py`：SQLite 连接级外键启用。
- `server/tests/test_domain_models.py`：SQLite 外键行为测试。
- `server/tests/test_uploads_api.py`：GET、多分块最终文件、并发兜底和迁移漂移测试。
- `android/README.md`、`server/README.md`、`docs/PROJECT_STATUS_AND_ROADMAP.md`、`docs/plans/2026-07-25-mvp-implementation.md`：事实状态校正。

预计新增：

- `docs/PROJECT_AUDIT_REPORT_2026-07-26.md`：原始独立审计报告。
- 本设计文档。

不新增生产依赖；MockWebServer 仅进入 Android 测试配置。

## 7. 验收标准

完成第一批必须同时满足：

1. 新增回归测试能证明旧的偏移协调逻辑会把临时状态查询错误错误地永久失败，修复后进入重试。
2. SQLite 每个应用连接启用外键，孤立外键写入测试失败。
3. 多分块最终文件字节与原始输入完全一致。
4. Android HTTP 请求方法、路径、头和正文均由测试锁定。
5. 服务端全部测试通过，Alembic 升降级和漂移检查通过。
6. Android 全部 JVM 测试通过。
7. Android Debug、Release 构建成功；lint 无代码错误。Release 仍允许保持未签名和未混淆，文档必须准确说明。
8. `git diff --check` 通过，敏感信息扫描无命中。
9. 文档不再把愿景当现状，也不再声称 Room 不保存内容 URI。

## 8. 后续衔接

第一批完成后，第二批以“一次性绑定码 → 设备 Token → 上传 owner 校验 → Android 配置入口”为单一纵向闭环。第二批不会继续沿用“手工输入设备 UUID”的路线，以避免制造无鉴权的临时产品接口。
