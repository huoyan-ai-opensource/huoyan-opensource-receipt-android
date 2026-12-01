# 参与开发

提交前阅读 AGENTS.md，保持 Java 11 源码和 API 24 兼容。运行 JVM 测试、设备数据库和 UI 测试，并构建 Debug / Release。设备与 SDK 未验证项应如实记录。

提交使用明确问题描述、改动行为、验证命令和结果。UI 修改沿用识物开源 App 的资源，不自行更改 dimen 缩放。新增依赖同步第三方声明。不得提交构建输出、local.properties、正式签名或业务照片。

GitHub Actions 只在手动触发时构建，不配置 push / PR 自动发布。远程仓库和首次公开发布由维护者决定。
