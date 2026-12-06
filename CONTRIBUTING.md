# 贡献指南（CONTRIBUTING）

感谢你对「指尖剧场（ZhijianTheater）」的关注！本仓库内置了机械化源码架构与安全棘轮单测（`OpenSourceSecurityRatchetTest`），提交 PR 前请确认所有单测与 Lint 通过。

## 工程红线

1. **体积与行宽限制**：单文件不超过 **580 行**，新增代码单行不超过 **140 字符**；超限请按职责拆分为独立文件或 `*Logic.kt`。
2. **禁止不安全写法**：
   - 禁止非空断言 `!!`；
   - 禁止中文假斜体 `FontStyle.Italic`（保持 `FontStyle.Normal`）；
   - 禁止匿名吞错 `catch (_: Exception)` 与在 UI/网络层裸捕 `Throwable`；
   - UI 层（`/ui/`）禁止直接 `import kotlinx.serialization.json.*` 或在主题包外硬编码 `Color(0x...)`；
   - 数据存储层（`/data/local/`）禁止反向依赖上层业务包。
3. **安全与隐私底线**：
   - 严禁在源码、日志或测试用例中硬编码任何 API Key、私有证书、个人设备序列号或本机绝对路径；
   - 严禁放宽 `network_security_config.xml` 的 `cleartextTrafficPermitted="false"` 与系统证书锚点约束。

## 本地验证命令

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```
