# spark_fix 2.1.12

**2026-12-14 · Minecraft 26.2 · Fabric 客户端 · Java 25**

文件名为 **`spark_fix-2.1.12.jar`**，直接替换旧版 JAR。仅安装在客户端，需 Fabric Loader 0.19.3+ 与 Fabric API。升级前请备份 `config/spark_fix/`、`config/spark_fix.properties` 和合影引用的截图。

## 更新内容

- **Collect Players 档案**：加强 ZIP 导入/导出的路径、重复文件、目录深度及容量校验。预览会随路径更改、取消和离页失效，解压/复制时响应取消，并在提交前复核档案是否变化。修复深层目录合并和空档案恢复时重复嵌套目录的问题。
- **档案读取**：当 `players.json` 路径被目录占用时，避免把档案当空列表或覆盖原内容；仍可查看最近一次成功读取的数据。
- **Structure Finder 清单**：保存失败后保留手动修改，继续编辑只更新被操作字段，并在重试时检测冲突。
- **愿望单订阅**：删除后重建订阅会清除旧未读通知状态，避免旧通知错误确认新订阅。
- **退出兼容**：将 TabTPS 清理移到单人世界断开之后，避免关闭窗口时内置服务器崩溃。为 Chat Patches 8.0.0 的异步首次保存保留对应世界注册表。
- **头颅位置高亮**：保留精确方块轮廓，增加深色描边和随距离补偿大小的外框；显示范围至少 256 格，并随有效视距扩展至最多 512 格。

## 验证情况

- JDK 25 与项目 Gradle Wrapper 构建成功。
- 档案导入、重试、订阅及状态处理的 100 项自动化断言通过。
- TabTPS / Chat Patches 退出和保存修复在隔离客户端中完成正常退出、直接关闭、重启恢复及切换世界场景验证。
- 高亮改动已编译，但尚未做游戏内视觉复看。真实服务器上的定位标记行为也未在本版重新验证。

详细内容见 [CHANGELOG.md](CHANGELOG.md)。

---

**English summary** — Version 2.1.12 strengthens collection archive validation and cancellation, preserves failed checklist edits, fixes TabTPS and Chat Patches shutdown behavior, and improves distant skull-location markers. The marker change has been compiled but has not yet received an in-game visual check. Back up `config/spark_fix/`, `config/spark_fix.properties`, and referenced screenshots before upgrading.
