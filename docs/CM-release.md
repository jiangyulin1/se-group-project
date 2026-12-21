# 构建和发行配置

开发默认版本为 `1.0.3-dev` / `10300`。版本名称与版本号可分别通过 Gradle 的 `releaseVersionName`、`releaseVersionCode` 属性覆盖。正式发行版本号须大于此前已安装的正式版本，团队应在封版前核准。

## 日常 CI

`main`、`dev`、`feat/**`、`fix/**`、`codex/**`、`docs/**`、`release/**` 的推送，以及面向 main/dev 的 PR，执行以下检查：

1. `:core:test` 与 `python3 -m unittest discover -s tools -p 'test_*.py'`。
2. `:app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`。
3. 比较 KSP 导出结果与已提交的 Room schema；新版本结构必须一起归档，结构漂移会令 CI 失败。
4. 核验未签名 Release APK 的包名、版本、非调试标记、ZIP 完整性和不超过 **25,000,000 字节**的体积。
5. 在临时目录通过 JDK keytool 生成一次性测试证书并签署 Release 副本，验证正确证书通过、错误证书被拒绝，测试副本和测试私钥随后删除。

归档产物包括测试 XML/HTML、数据库 schema、Debug APK 和**未签名** Release APK。临时签名测试不产生正式发行包，不上传测试签名副本或 keystore。

## 正式签名流程

`.github/workflows/release.yml` 只允许从 `main` 手动触发，构建并上传经过证书指纹校验的正式签名 APK。它不会创建 Git 标签、GitHub Release 或发布到应用市场。

组长需先在 GitHub 的 `release` environment 配置部署分支限制为 main，并设置团队需要的审批人；仅在工作流中写出环境名称不会自动启用这些保护。正式私钥由团队保管，不加入 Git 仓库。

| 设置位置 | 名称 | 内容 |
| --- | --- | --- |
| Environment secret | `ANDROID_KEYSTORE_BASE64` | 团队正式 keystore 文件的 Base64 内容 |
| Environment secret | `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| Environment secret | `ANDROID_KEY_ALIAS` | 正式签名条目的 alias |
| Environment secret | `ANDROID_KEY_PASSWORD` | 该条目的密码 |
| Environment variable | `ANDROID_RELEASE_CERT_SHA256` | 正式签名证书的 SHA-256 指纹，支持带冒号或连续 64 位十六进制 |

手动运行时填写 `version_name` 和 `version_code`。工作流验证输入后将 keystore 解码到 runner 临时目录，通过环境变量交给 Gradle；构建后调用 `apksigner verify` 并核对预期证书，最后删除临时 keystore。当前仅接受所有 SDK 范围均使用同一固定证书的单签名包；证书轮换需另行设计和核准。缺少签名材料或证书不匹配时失败，不回退到 Debug 证书作为正式签名。

本次修复只准备和验证构建流程。正式签名材料、环境保护设置、实际正式签名包和手机安装验收，由团队后续提供和执行；当前未对这些外部步骤作完成声明。
