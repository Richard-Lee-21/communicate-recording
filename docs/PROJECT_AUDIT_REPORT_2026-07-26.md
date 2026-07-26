# 沟通记录系统 — 代码接管审计报告

- **审计日期**：2026-07-26
- **审计人**：齐活林（交付总监）/ 软件开发团队
- **代码基线**：`main` @ `425d7a3`（文档提交）；MVP 实现基线 `3e018e9`
- **范围**：Android 客户端（Kotlin/Compose/Room/WorkManager/OkHttp）+ FastAPI 服务端（Python/SQLAlchemy 2/Alembic）
- **方法**：逐文件静态阅读 + 三路并行专项审计（Android 功能链路 / Android 工程·安全·文档 / 服务端）+ **服务端 pytest 实跑验证**（25 passed）

---

## 1. TL;DR（一句话结论）

> **路线图声称的"MVP 基础采集与断点上传链路已完成"在代码层面基本成立**——扫描、Room 任务库、WorkManager 调度、1 MiB 断点续传、服务端顺序校验/哈希复验/原子改名全部真实落地且质量高；但**安全鉴权缺口、若干潜在健壮性/测试覆盖缝隙、以及文档与代码的两处明显矛盾**意味着：它目前是"可信的 MVP 基线"，而非"可交付成品"。上线前必须补齐鉴权与资源归属校验。

---

## 2. 路线图声明 vs 实际代码 对照总表

判定图例：✅ 已核实（Verified）｜🟡 部分/有瑕疵（Partial）｜❌ 矛盾/未落实（Contradicted）｜➖ 已知未做（符合路线图 4.x）

### 2.1 Android 工程基础
| 声明 | 判定 | 证据 |
|---|---|---|
| Kotlin/Compose/Room/WorkManager/OkHttp 工程 | ✅ | `android/app/build.gradle.kts:51-78`（room 2.7.2 / work-runtime 2.11.2 / okhttp 5.3.0 / compose-bom） |
| minSdk 28 / targetSdk 35 | ✅ | `build.gradle.kts:14-15` |
| SAF 录音目录选择 + 持久只读授权 | ✅ | `SafOemRecordingSource.kt:25-54`（持久读权限校验）、`MainActivity.kt:39-55`（OpenDocumentTree + takePersistableUriPermission） |
| 可替换 `OemRecordingSource` 接口，未写死 OPPO 路径 | ✅ | `OemRecordingSource.kt` 接口 + `SafOemRecordingSource`/`FakeOemRecordingSource`/`UnconfiguredOppoRecordingSource` 实现 |
| 常见音频 MIME/扩展名识别 | ✅ | `AudioFileClassifier.kt` |
| Debug 允许局域网 HTTP / Release 禁止明文 HTTP | 🟡 **成立但靠默认行为** | Debug 清单 `usesCleartextTraffic="true"`（`src/debug/AndroidManifest.xml:3`）；**主清单未声明该标志、也无 networkSecurityConfig**（`src/main/AndroidManifest.xml`）→ 在 API 28+ 的 Release 构建中平台默认禁止明文，故"Release 禁止"成立；但 App 自身 URL 校验仍**接受 http 协议**（`UploadConnectionSettingsStore.kt:82-85`），Release 下会被平台在连接层拒绝而报难懂的错误，而非在配置时干净拒绝（见§5.2）。 |

### 2.2 本地扫描与任务数据库
| 声明 | 判定 | 证据 |
|---|---|---|
| Room 持久化上传任务 | ✅ | `UploadDatabase.kt` / `UploadTaskEntity.kt` / `UploadTaskDao.kt` |
| 状态 PENDING/UPLOADING/RETRY_WAIT/COMPLETED/FAILED | ✅ | `UploadTaskStatus.kt:3-8` |
| 内容 URI 唯一约束 + 先查重再算哈希 | ✅ | `UploadTaskEntity.kt` 唯一索引；`RecordingScanner.kt:55-70`（先 `getTaskByContentUri` 再 `inspectCandidate`） |
| 跳过最近 2 分钟仍在写入的文件 | ✅ | `RecordingScanner.kt:62` + `RECENT_FILE_THRESHOLD_MS = 2*60*1000` |
| 计算 SHA-256/大小/安全文件名/MIME | ✅ | `ContentResolverCandidateInspector.kt` |
| 稳定幂等键（设备UUID+URI+修改时间+大小+哈希） | ✅ | `RecordingScanner.kt:77-86` + `IdempotencyKeyFactory.kt`（排序+长度前缀编码） |
| 单个损坏/不可访问文件不阻断其余 | ✅ | `RecordingScanner.kt:53-112`（`try/catch(_) { continue }`） |

### 2.3 后台调度
| 声明 | 判定 | 证据 |
|---|---|---|
| 唯一 30 分钟周期扫描 | ✅ | `RecordingScheduler.kt:24-35`（`PeriodicWorkRequestBuilder(30, MINUTES)` + `enqueueUniquePeriodicWork(...,KEEP)`） |
| 启动唯一即时扫描 | ✅ | `RecordingScheduler.kt:37-46`；`RecordingApplication.kt` 启动时调用 |
| 扫描不需网络 | ✅ | 扫描请求无 Constraints |
| 上传需网络 | ✅ | `RecordingScheduler.kt:49-51`（`NetworkType.CONNECTED`） |
| 同时仅一个上传 Worker | ✅ | `enqueueUniqueWork(UPLOAD_QUEUE_WORK_NAME, KEEP)`（唯一链保证 ≤1） |
| 每次最多 20 个任务 | ✅ | `UploadQueueWorker.kt:48,83`（`MAX_TASKS_PER_RUN = 20`） |
| 进程死后恢复 UPLOADING 任务 | ✅ | `UploadQueueWorker.kt:45` `resetInterrupted` → `UPLOADING→RETRY_WAIT` |
| 协程取消正常传播（不误判失败） | ✅ | 所有 `catch` 均 `throw e`（CancellationException 不被吞） |

### 2.4 Android 断点上传客户端
| 声明 | 判定 | 证据 |
|---|---|---|
| 1 MiB 顺序分块 | ✅ | `UploadTaskProcessor.kt:299` |
| 本地保存服务端会话 ID + 已确认偏移 | ✅ | `updateProgress` 持久化 `serverUploadId`+`confirmedOffset` |
| 重跑先读服务端状态，从确认偏移续传 | ✅ | `UploadTaskProcessor.kt:80-84`（有 ID 走 getStatus，取 `receivedBytes`） |
| 偏移冲突：关流→按服务端重定位→续传 | ✅ | `:161-196`（reconcile 分支，重开流到 `serverOffset`） |
| 大文件仅在重定位时重开流 | ✅ | 循环前单次 `openStream`；仅 reconcile/null 时重开 |
| 严格校验服务端返回字段 | ✅ | `validateSession` `:227-249`（含状态白名单——见§5.1 BUG-1 隐患） |
| 必须调 complete；仅服务端 COMPLETED 才本地完成 | ✅ | `:209-215` |
| 安全错误分类，不存堆栈/私有路径/完整 URI | 🟡 | 错误文案仅为安全类别（"Network error"等）；**但任务表确实持久化了完整 `contentUri`**（见§5.4 矛盾-1） |

### 2.5 服务端基础与上传接口
| 声明 | 判定 | 证据 |
|---|---|---|
| FastAPI + SQLAlchemy 2 + Alembic 异步 | ✅ | `main.py` / `database.py`（`create_async_engine`）/ `alembic/env.py` |
| 6 个领域模型（project/teacher/device/contact/binding/upload） | ✅ | `app/models/*` 均存在 |
| Project 创建/查询 API | ✅ | `routes/projects.py` |
| 4 个断点上传 API | ✅ | `routes/uploads.py:24/40/49/61` |
| 设备+幂等键联合去重 | ✅ | `upload.py:41-45` 唯一约束；`upload_service.py:63-68` + `:99-110` 并发兜底 |
| 服务端生成临时/最终文件名，不信任客户端路径 | ✅ | `upload_service.py:157-160/204/253`（`{id}.part`/`{id}.bin`/`tmp_{id}_{uuid}.tmp`）；`original_filename` 仅作元数据，从不拼入路径（grep 确认） |
| 分块按服务端确认偏移顺序写入 | ✅ | `uploads.py:53`（`Upload-Offset` 头）；`upload_service.py:147-154` 先校验，`:187-202` 加锁复校 |
| 默认单块 8 MiB / 单文件 2 GiB | ✅ | `config.py:15-16` |
| complete 重校验总大小 + 完整 SHA-256 | ✅ | `upload_service.py:280-308` |
| 临时文件 + fsync + 原子 rename | 🟡 | `:217-218` flush+fsync、`:311` `os.replace` 原子改名；**缺目录项 fsync**（见§5.3） |
| 迁移 `0002_create_upload_sessions` | ✅ | `alembic/versions/0002_*.py`；链路 `0001→0002` 自洽 |

> ⚠️ **配套发现**：`device/teacher/contact/teacher_binding` 模型已建立，但**服务端目前没有任何针对它们的 API 路由**（仅有 `health`/`projects`/`uploads`）。即"基础数据模型"成立，但 CRUD/注册/绑定流程尚未接入——这与路线图 §4.1 "服务端尚无完整的设备注册、一次性绑定码"一致（属预期未完成）。

### 2.6 安全与仓库
| 声明 | 判定 | 证据 |
|---|---|---|
| .gitignore 排除密钥/DB/上传文件/venv/构建产物 | ✅ | 根 `.gitignore`（`.env`、`.venv/`、`uploads/`、`data/`、`*.db`、`**/build/` 等） |
| 仓库无明文密钥 | ✅ | 全文 grep `API_KEY/SECRET/token/password` 命中 0；`.env.example` 无真实凭据 |
| 发布密钥扫描无明文 | ✅ | 同上 |

### 第 3 节 验证结果
| 检查项 | 路线图声明 | 本审计结论 |
|---|---|---|
| Android JVM 单元测试 136 项通过 0 失败 | 声称 136/0 | 🟡 **计数吻合，未实跑**：15 个测试文件 `@Test` 合计正好 **136**（Idempotency 17 / AudioClassifier 7 / Merger 7 / Model 18 / Scheduler 3 / Settings 6 / OkHttpApi 1 / Normalizer 17 / Matcher 13 / Scanner 6 / Retry 8 / WorkerLogic 3 / Entity 12 / Processor 11 / Repository 7）。本环境无 Android SDK/Gradle，**无法执行**，故"0 失败"未经运行验证（见§5.3 测试缝隙）。 |
| 服务端 pytest 25 项通过 0 失败 | 声称 25/0 | ✅ **已实跑验证**：本审计新建 venv 安装依赖并运行 `pytest -q` → **`25 passed in 4.96s`**。25 个测试函数与声称数量完全吻合。 |
| Android Debug/Release APK 构建成功 | 声称 | ➖ 未在本环境构建（无 Android SDK）。 |
| Android Lint 无代码错误 | 声称 | ➖ 未运行。 |
| Alembic 当前与 head 均为 0002 | 声称 | ✅ 迁移链自洽（仅两个迁移，head=0002）。 |
| Release 明文网络未启用 | 声称 | 🟡 成立（见 §2.1 说明）。 |

---

## 3. 我独立验证的结果

- **服务端测试实跑**：创建隔离 venv（`C:/Users/lbshw20231101a/.workbuddy/binaries/python/envs/cr-server`），`pip install -e ".[dev]"`，运行 `pytest -q` → **25 passed**。→ 路线图"服务端 25 项通过 0 失败"**由本审计独立证实**。
- **Android 测试未实跑**：环境无 Android SDK/Gradle，仅完成 `@Test` 计数核对（=136）。"0 失败"为声称值，未经执行证明。

---

## 4. 总体评估：路线图"已完成 MVP"是否成立？

**成立（作为 MVP 基线）**。逐项声明的核心行为在代码中均可以找到可信实现，且关键链路（扫描→去重→哈希→幂等→断点续传→偏移冲突重定位→complete 哈希复验→原子落盘）在 Android 与服务端两侧都正确闭环。无致命崩溃或数据丢失路径。

**但尚未达到"可演示/可交付成品"**，原因集中在三点：
1. **安全鉴权缺口**（§5.1）——最高优先级风险。
2. **若干潜在健壮性/测试覆盖缝隙**（§5.2、§5.3）——多worker 竞态、状态白名单过严、关键集成缝未测。
3. **文档与代码两处矛盾**（§5.4）——`android/README.md` 称"尚未实现断点上传/后台同步"与代码事实相悖；`docs/plans` 描述远超当前实现的"完整 MVP"。

---

## 5. 发现的问题（按严重度）

### 5.1 安全 / 鉴权（🟠 中危为主，最高优先级）

- **[中危] 上传链路无真实鉴权，且资源未与设备主体绑定。**
  - 服务端：`/api/projects/*` 与 `/api/uploads/*` 全部 **无任何认证/授权**（`routes/*.py` 中 `Depends` 仅用于 db/settings；全文无 `Authorization`/`API_KEY` 校验）。路线图 §4.4 已声明鉴权未做，属已知缺口。
  - **超出"无鉴权"本身的额外缺陷**：`device_id` 由客户端在 JSON body 中**自报**（`schemas/upload.py`、`upload_service.py:56` 仅按 id 查存在）；且对任一 `upload_id` 的 GET/PUT/POST **不做 owner 校验**。即使未来补了登录，上传资源也未绑定到"当前登录设备"——任何能构造 UUID 的调用方都可查询（泄露 `idempotency_key`、`content_sha256`）、续写或 complete 他人会话。建议鉴权落地时从认证主体派生 `device_id` 并对资源做 owner 校验。
  - Android 侧：`CreateOrResumeRequest` 以明文 `deviceId` 自报，`OkHttpResumableUploadApi` 不加签名/Token（见 Explore-1 BUG-2）。
- **[中危] 明文传输校验过松。** `UploadConnectionSettingsStore.normalizeAndValidateBaseUrl` 接受 `http` 与 `https`（`UploadConnectionSettingsStore.kt:82-85`）。Release 虽因平台默认禁明文而在连接层拒绝，但用户可在配置时填入 http 而不被即时拒绝，得到的是难懂的连接错误而非干净校验提示。建议：Release 构建下（`BuildConfig.DEBUG` 判断）拒绝 http，或显式加 `networkSecurityConfig`。
- **[低] 信息泄露面**：`GET /api/uploads/{id}` 对任意 UUID 返回完整会话含 `idempotency_key` 与 `content_sha256`（`uploads.py:40-46`）。UUID 熵高，实际风险低，但属越权读取面。
- **[良好] 路径穿越：无。** 所有落盘文件名由 `session.id`（UUID）或 `uuid4().hex` 生成，从不拼入 `original_filename`。
- **[良好] 密钥：无。** 仓库无明文密钥，`.env` 已被忽略。

### 5.2 正确性 / 健壮性（潜在 bug，非阻塞）

- **[中危/潜在] 会话状态白名单过严，可能把健康的上传误判为永久 FAILED。** `validateSession` 仅接受 `PENDING`/`COMPLETED`（`UploadTaskProcessor.kt:243-244`），并应用于分块响应与 createOrResume/getStatus。若服务端对"部分已上传"会话返回中间态（如 `UPLOADING`/`IN_PROGRESS`），客户端会抛异常并路由到 `handlePermanentError` → 任务**永久 FAILED**。建议同时接受显式的非终态（in-progress）状态。
- **[中危/部署前提] 服务端跨进程竞态。** 上传偏移串行化依赖**进程内** `asyncio.Lock`（`upload_service.py:21-36`，代码自承仅适用单进程单节点）。若以 `uvicorn --workers N` 或多节点部署，两 worker 均可越过"加锁前"的 offset 校验，进程内锁无法跨进程串行化，可能导致乱序写入/损坏。当前单进程 MVP 安全，但属上线前提。
- **[低] 上传 Worker 不自重排。** `UploadQueueWorker.doWork` 处理完 ≤20 个任务后返回 `Result.success()`（`UploadQueueWorker.kt:74`），若仍有积压，需等下一个 30 分钟周期扫描或下次 `enqueueUploadQueueWork`。建议当 `processedCount == MAX` 且仍有非终态任务时主动 `enqueueUniqueWork` 续跑。
- **[低] FAILED 任务无清理/无重试上限。** FAILED 任务永久堆积（`UploadTaskRepositoryTest` 确认不再被认领）；一个永久失败任务（如文件截断）常驻 DB。建议加保留/清理策略与最大尝试次数→FAILED 的明确转化。
- **[低] `UploadQueueConverters.toStatus` 用 `valueOf` 无兜底**（`UploadQueueConverters.kt:10`）：DB 中若写入未知状态字符串，读取时会抛异常，可能拖垮 Worker。
- **[低] `ServerUploadSession` 非空字段无默认值**（`ServerUploadSession.kt:11-16`）：`createdAt/updatedAt/originalFilename/contentType` 为非空 `String` 无默认；Gson 在稀疏响应下会留 `null`，配合 Kotlin 非空类型存在潜在 NPE（当前逻辑未读取这些字段，未触发，但脆弱）。
- **[低] `updateProgress` 返回值被忽略**（`UploadTaskProcessor.kt:87-92`）：若仓库层 no-op（返回 false），处理器以内存中旧 offset 继续；单 Worker 设计下概率低，建议加防御性校验。

### 5.3 测试覆盖缝隙

- **[中] Android 关键集成缝基本未直接测试：**
  - `RecordingSchedulerTest`（3 例）仅断言常量名/30 分钟/退避下限，**未**实测 `KEEP` 唯一性、`NetworkType.CONNECTED` 约束、周期 vs 即时区别——而这正是 §2.3 核心。
  - `OkHttpResumableUploadApiTest` **仅 1 例**（坏 URL 校验）。分块 `PUT`+`Upload-Offset` 头序列化、`complete`、错误体截断、`expectedOffset` JSON 解析、可重试分类（408/429/5xx）、Gson 响应解析——**整条网络线格式基本未测**。
  - **真实 `UploadQueueWorker.doWork()` 未被单测**：`UploadQueueWorkerLogicTest` 是**重新实现**循环来测仓库，而非调用真实 Worker，故 `resetInterrupted` 调用、缺配置短路、Result 映射均未验证。
  - `ContentResolverCandidateInspector` / `SafOemRecordingSource` / `ContentResolverUploadContentSource` **无专用测试**，其真实 Android API 行为（哈希计算、skip、文件名清洗、MIME 回退）仅通过 Fake 在 `RecordingScannerTest` 中间接覆盖。
  - `UploadTaskProcessorTest` 缺：`IOException`(网络)→RETRY_SCHEDULED、429/503→重试、缺连接配置路径、末块（<1MiB）边界。
- **[中] 服务端多分块字节顺序未通过读最终文件验证。** `test_sequential_chunks`（`test_uploads_api.py:206-237`）仅断言 `received_bytes` 计数；只有单分块路径验证了文件字节。若 append 的 seek/顺序出 bug，跨多分块不会被发现。
- **[中] 并发创建去重兜底分支未测。** `upload_service.py:99-110` 的 `IntegrityError→resume` 兜底未被测试（`test_metadata_conflict` 走的是"已存在且不匹配→409"分支）。
- **[低] `GET /api/uploads/{id}` 成功路径未测**（仅测 404）。
- **[低] 迁移漂移无自动检测。** 测试除 `test_alembic_0002` 外均用 `Base.metadata.create_all` 建表，而非真实执行 Alembic 迁移；且没有"模型 vs 迁移"自动比对（autogenerate check）。建议加一条"迁移 head 与 metadata 一致"的校验测试。
- **[低/耐久性] 服务端 `os.replace` 后缺目录项 fsync**（`upload_service.py:311` 之后无），文件数据已 fsync，但掉电时目录项理论上可能延迟可见 rename。锁表 `_session_locks` 按 session id 永久驻留不回收（长生命周期服务有内存增长）。

### 5.4 文档与代码矛盾（🟠 需修正文档）

- **矛盾-1（隐私声明字面不符）：** 路线图 §2.4.8 称"不在数据库中保存……完整内容 URI"，但 `UploadTaskEntity` 对**每个任务都持久化 `contentUri`**（功能上续传需要）。错误**文案**安全部分成立，但"DB 不含内容 URI"的字面声明不成立——该 URI 会暴露用户所选文档树/目录结构。建议在路线图将该条精确表述为"错误记录中不保存堆栈/私有路径/完整 URI；任务表为续传需要保留内容 URI"。
- **矛盾-2（`android/README.md` 过时/错误）：** README "当前边界"称"**当前仅为基础工程，尚未实现生产级录音扫描、断点上传、后台同步和服务端登录鉴权**"。经代码核实，**扫描、断点上传、后台同步均已实现**（§2.2–2.4 全 ✅）；未做的是"配置页/设备绑定/鉴权"（属 §4.1 预期未完成）。README 该段与路线图及代码事实**直接矛盾**，会误导接手者。建议修订 README 当前边界，与路线图 2.x/4.x 对齐。
- **矛盾-3（`docs/plans/2026-07-25-mvp-implementation.md` 过度描述）：** 该计划文档把"MVP"写成包含 **Web(React)/AI(qwen3.7-plus)/ASR(fun-asr-flash)/Hilt/MediaRecorder/Retrofit** 的完整产品，远超当前代码（代码无 Web、无 Hilt、无 Retrofit、无 MediaRecorder，仅 OkHttp）。路线图本身已正确将其收缩为"基础链路"，但计划文档若被当作现状阅读会严重误导。建议在该计划文档顶部标注"目标愿景 / 非当前实现"，或拆为 `PLAN`（愿景）与 `STATUS`（现状）两份。

### 5.5 工程 / 构建细节

- **[低] Release 未混淆/压缩。** `build.gradle.kts:24` `isMinifyEnabled = false`。非声明项，但作为内部分发 App，建议 Release 开启 R8 混淆。
- **[低] `allowBackup="true"`**（`AndroidManifest.xml:8`）：默认允许 adb 备份，可能导出含 `contentUri` 与连接配置的 Room DB。企业内部分发建议视情况设 `false` 或定义 `backupRules`。
- **[中危/关键落差] 上传链路"已完成却处于休眠态"。** 服务端地址/设备 UUID 的写入入口（`UploadConnectionSettingsStore.setBaseUrl`/`setDeviceUuid`）**只在测试中出现，没有任何生产 UI 调用**；`MainActivity` 仅做 SAF 目录选择，不写连接配置。因此运行时 `getSettings()` **恒为 `null`**，`RecordingScanner`/`UploadQueueWorker` 会直接短路返回（`RecordingScanner.kt:38-46`、`UploadQueueWorker.kt:28-30`），**整条扫描→上传链路实际无法被触发**。这与 §4.1"App 尚无配置页面"一致，但意味着：在 P0-A 配置页落地前，"已完成 MVP 上传链路"在真机上**跑不起来**——属于"代码完备、入口缺失"的预期错配，必须在 P0-A 优先补齐。
- **[低] OkHttp 默认客户端无证书固定（certificate pinning）。** 即便未来强制 https，仍建议对已知服务端域名做证书固定，降低中间人风险。
- **[良好] 路线图 §4.1"尚未完成"项经核查均属实：** 无服务器地址/设备 UUID 配置页（`MainActivity` 仅为 SAF 目录选择脚手架，无 URL/UUID 配置 UI、无任务概览/重试入口）、无设备注册/绑定码 API（服务端仅 projects+uploads 路由）、无 OPPO A1i 真机验证。与路线图自洽。

---

## 6. 建议的下一步（对应路线图 P0-A / P0-B / P0-C）

按优先级：

1. **🔴 先补鉴权与资源归属（P0-B 前提，也是生产化 §4.4 起点）**
   - 设备注册/一次性绑定码 API（§4.1、§5.1）。
   - 所有 `/api/*` 加认证；从认证主体派生 `device_id`；上传资源做 owner 校验。
   - Release 下拒绝 http（`BuildConfig.DEBUG` 判断或 `networkSecurityConfig`）。
2. **🟠 修状态白名单过严（BUG-1）**：`validateSession` 接受显式 in-progress 状态，避免健康上传被误判 FAILED。
3. **🟠 补关键集成测试**：`RecordingScheduler` 真实 WorkManager 约束、`UploadQueueWorker.doWork` 真实调用、`OkHttpResumableUploadApi` 线格式、服务端**多分块读最终文件验证字节顺序** + 并发去重兜底分支。
4. **🟠 明确单进程部署前提**：在部署文档中固化"单进程单节点"；若要多 worker，须引入分布式锁（如 Redis）。
5. **🟡 修文档矛盾**：修订 `android/README.md` 当前边界；为 `docs/plans` 加"愿景≠现状"标注；精确化路线图 §2.4.8 的 URI 表述。
6. **🟡 健壮性小项**：Worker 自重排、FAILED 清理/重试上限、`toStatus` 兜底、`ServerUploadSession` 默认值、rename 后目录 fsync、锁表回收。
7. **实跑验证**：在具备 Android SDK 的环境跑 `./gradlew testDebugUnitTest` 与 `assembleDebug/Release`，用真机（OPPO A1i）完成 P0-C 真机适配与端到端联调（§4.1/§5 P0-C）。

---

## 7. 审计覆盖与文件清单

### 本审计直接阅读/运行的文件（主理人第一手核验）
- 服务端：`app/services/upload_service.py`、`app/routes/uploads.py`、`app/models/upload.py`、`app/config.py`、`pyproject.toml`、`tests/*`（实跑 pytest → 25 passed）
- Android：`uploadqueue/UploadTaskProcessor.kt`、`network/OkHttpResumableUploadApi.kt`、`worker/UploadQueueWorker.kt`、`worker/RecordingScheduler.kt`、`scan/RecordingScanner.kt`、`source/SafOemRecordingSource.kt`、`build.gradle.kts`、`src/main/AndroidManifest.xml`、`src/debug/AndroidManifest.xml`、`settings/UploadConnectionSettingsStore.kt`、`MainActivity.kt`；并对 `android/app/src/main` 全量 grep 密钥/硬编码 URL（命中 0）
### 并行专项审计覆盖（三路 Explore 代理）
- Android 功能链路（§2.2–2.4 全部 29 个生产文件 + 11 个测试文件）
- Android 工程/安全/文档（build/manifest/SAF/auth/settings/matcher/merger/normalizer/model/README/docs）
- 服务端（§2.5–2.6/§3 全部 31 个文件）
### 未覆盖 / 仅计数未实跑
- Android 单元测试**未执行**（环境无 Android SDK）；`matcher`/`merger`/`normalizer`/`model`/`OemRecordingSettingsStore` 等纯逻辑模块经单测覆盖（合计 61/136 例）但未进入本轮深度审计。

---

## 8. 一句话给接手者的提醒

> 代码比路线图看起来更"真"——断点上传链路确实可用且写得克制、正确；**真正的风险不在功能缺失，而在"还没人守门"**：没有鉴权、没有资源归属、状态机偏严、关键集成缝没被测、还有一份会说"啥都没做"的过时 README。**先修门（鉴权+文档），再谈真机联调。**
