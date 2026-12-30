# IDE Kotlin 语言服务器误报备忘（2026-12-29）

> 触发：在 Qoder 中打开 `assistant/desktop/core/src/test/kotlin/com/landosol/toolbox/labyrinth/LabyrinthConfigShareTest.kt` 时编辑器显示报错，但文件本身可以正常编译、测试全绿。本备忘记录原因与后续处理方案，**暂不处理**。

## 一、结论

`LabyrinthConfigShareTest.kt` **没有真实编译错误**：

- `.\gradlew.bat :core:compileTestKotlin --rerun-tasks` → `BUILD SUCCESSFUL`，该文件无 error、无 warning。
- `.\gradlew.bat :core:test --tests 'com.landosol.toolbox.labyrinth.LabyrinthConfigShareTest'` → 22 tests，0 failures。

编辑器中的报错来自 Qoder 的 Kotlin 语言服务器（`fwcd.kotlin-0.2.36` 自带的 `kotlin-language-server 1.3.13`）在仓库根目录下的全工作区扫描：它把 `vendor/LimingjieDesktop` 这份**同包名、同类名的旧基线快照**也当成源码一起编译，产生重复声明冲突诊断，并最终把语言服务器自身压崩。

## 二、证据（2026-12-29 日志）

日志文件：`%APPDATA%\Qoder\logs\20261229T100007\window1\exthost\output_logging_20261229T100010\8-Kotlin.log`

| 时间 | 事件 |
|---|---|
| 10:09:41 | 语言服务器启动，工作区根为 `d:\Code\dark-knight-helper`，加入 **1474 个 .kt 文件** |
| 10:12:56 | `KotlinExceptionWithAttachments: No descriptor for named declaration of type ... KtNamedFunction`（`lintAll` 全量编译崩溃） |
| 10:14:19 | `NoDescriptorForDeclarationException: Descriptor wasn't found for declaration CLASS`（再次崩溃） |
| 10:14:45 | `Reported 1 diagnostics in .../labyrinth/LabyrinthConfigShareTest.kt`；同批 `Difficulty7Guild1Preset.kt` 为 `No diagnostics` |
| 10:16:52 | `java.lang.OutOfMemoryError`（thread `client` / `async3`），语言服务器死亡，此后所有 LSP 请求超时 |

文件分布对照（排除 `build`）：

| 路径 | 内容 | 是否参与 Gradle 构建 |
|---|---|---|
| `assistant/desktop/...` | 当前正式工程（约 742 个 .kt） | 是（`settings.gradle` 在 `assistant/desktop`） |
| `vendor/LimingjieDesktop/...` | 外部旧基线快照（716 个 .kt，`.gitignore` 已忽略） | 否 |
| `.cache/head-check/...` | 本地临时分析副本（616 个 .kt，`.gitignore` 已忽略） | 否 |

- `LabyrinthConfigShareTest.kt`、`LabyrinthConfigShare.kt`、`LabyrinthStrategySettings.kt` 等同时存在于 `assistant/desktop` 与 `vendor/LimingjieDesktop`，包名均为 `com.landosol.toolbox.labyrinth`，因此产生重复声明。
- `Difficulty7Guild1Preset.kt` 只存在于当前工程，所以同批检查无诊断，反向印证了重复源是误报根源。

## 三、根因说明

1. Gradle 工程根在 `assistant/desktop`，而 Qoder 打开的工作区根是总项目目录 `d:\Code\dark-knight-helper`（其下没有 `build.gradle.kts`）。
2. Kotlin 语言服务器无法按 Gradle 工程划分源码集，退化为「把工作区根下所有 .kt 当一个模块编译」。
3. `vendor/` 在 `.gitignore` 中但语言服务器的排除列表（`.git/.hg/.svn/.idea/.../bin/build/node_modules/target`）不包含 `vendor`，于是旧快照被一并编译；当前工程与旧快照的 API 差异 + 重复类声明导致编译器后端内部异常，随后 OOM。

## 四、后续处理方案（暂未执行）

任选其一即可：

1. **把 `vendor/LimingjieDesktop` 移出仓库目录**（例如移到 `D:\reference\LimingjieDesktop`）。它本来就被 `.gitignore` 忽略、不参与构建，是最彻底的做法；需确认其他脚本/文档是否引用该路径。
2. **只以 `assistant/desktop` 作为工作区根打开 Qoder**（或从当前工作区移除 `vendor` 目录）。
3. **关闭或禁用 Kotlin 扩展的语言服务器**（`kotlin.languageServer.enabled=false`，仅保留语法高亮），改用 `gradlew :core:compileTestKotlin` 做真实诊断。

补充：语言服务器 OOM 死亡后，IDE 中残留的红色标记不可信，重载窗口（Reload Window）可恢复服务；若已移出 `vendor`，重启后误报应消失。

## 五、当前状态

- 已采用方案 3（2026-12-29）：在 `%APPDATA%\Qoder\User\settings.json` 增加 `"kotlin.languageServer.enabled": false`（原文件备份为 `settings.json.bak-20261229`），保留语法高亮，停用 Kotlin 语言服务器的诊断/补全；需重载窗口或重启 Qoder 生效。
- 未移动 `vendor/LimingjieDesktop`，未改动仓库构建配置。
- 真实诊断改用 `gradlew :core:compileTestKotlin`（或全量 `:core:test`）。
- 代码与测试未受影响：全量 `:core:test` 通过（253 suites / 2437 tests，0 failures）。
