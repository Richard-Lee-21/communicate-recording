# Communicate Recording — Android

工作机通信采集与项目沟通管理系统的 Android 客户端基础工程。

## 目标环境

- 设备：OPPO A1i（8 GB + 256 GB）
- 系统：Android 14 / ColorOS 14
- 语言：Kotlin 2.1.0
- UI：Jetpack Compose / Material 3
- 最低 SDK：28（Android 9）
- 目标 SDK：35
- 构建系统：Gradle 8.9 Wrapper

## 当前基础模块

| 模块 | 说明 |
|------|------|
| `PhoneNumberNormalizer` | 中国手机号归一化，去除空格、连接符和国家码前缀 |
| `IdempotencyKeyFactory` | 生成稳定的 SHA-256 幂等键 |
| `OemRecordingMatcher` | 根据多个维度匹配通话记录和 OEM 录音文件 |
| `ManualPatchMerger` | 合并 AI 补丁，不覆盖已被人工锁定的字段 |
| `OemRecordingSource` | OEM 录音文件发现接口；ColorOS 目录待真机部署时配置 |
| `DailyCommunicationApi` | 通过设备绑定读取当天名单，并显式开始、结束沟通轮次 |
| `DailyCommunicationReducer` | 保证一人一轮、结束后空闲、重复沟通不重排 |
| `DailyCommunicationScreen` | 同一可滑动名单展示待沟通、正在沟通和灰色可重复沟通项 |

## 当天沟通流程

App 默认首页为项目经理安排的当天沟通名单。列表始终保持项目经理顺序：

- 待沟通项显示“开始沟通”。
- 正在沟通项高亮，并提供独立“结束沟通”按钮。
- 已沟通项灰色显示“已沟通 N 次”，但“再次沟通”仍可点击。
- 结束后 App 重新读取名单并定位下一位待沟通人员，不自动开始。
- 顶部把去重后的已沟通人数与总沟通轮次数分别展示。

手机使用已保存的服务器地址和设备 UUID，通过服务端活动绑定解析老师和项目。
老师端不输入老师 ID，也不能创建、增删或重排当天名单。设备尚未绑定时首页
只提示联系管理员。

## 构建与测试

本地构建需要 JDK 17 和 Android SDK。可通过标准环境变量提供 SDK
位置，也可在未提交的 `local.properties` 中配置 `sdk.dir`。

在 `android` 目录执行：

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
.\gradlew.bat assembleRelease
.\gradlew.bat lintDebug
```

首次构建需要下载 Android/Gradle 依赖。若开发网络需要代理，请仅在本机环境中配置代理，不要把个人代理地址提交到仓库。

Debug APK 输出位置：

```text
app\build\outputs\apk\debug\app-debug.apk
```

## 当前边界

- 客户端不负责录制通话，只发现并上传 ColorOS 已保存的通话录音文件。
- 录音目录和文件名规则将在拿到真机部署时确认，本阶段使用可替换的数据源接口。
- 扫描、Room 上传队列、WorkManager 调度、断点上传和当天沟通名单核心组件已经实现并有 JVM 单元测试。
- 上传块大小为 1 MiB；实际读取长度为 `min(chunkSize, totalSize - confirmedOffset)`，因此最后一个短块是有效且必须支持的边界。
- 一次性绑定码、服务端登录鉴权、设备所有权校验、现场麦克风录音服务、真实服务器端到端联调和 OPPO A1i 真机验证尚未完成，当前不是可交付产品。
