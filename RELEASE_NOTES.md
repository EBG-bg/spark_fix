# spark_fix 2.2.0

**2026-12-19 · Minecraft 26.2 · Fabric 客户端 · Java 25**

文件名为 **`spark_fix-2.2.0.jar`**，直接替换旧版 JAR。仅安装在客户端，需 Fabric Loader 0.19.3+ 与 Fabric API。升级前请备份 `config/spark_fix/`、`config/spark_fix.properties` 和合影引用的截图。

## 更新内容

- **Collect Players 档案**：加强 ZIP 导入/导出的路径、重复文件、目录深度及容量校验。预览会随路径更改、取消和离页失效，解压/复制时响应取消，并在提交前复核档案是否变化。修复深层目录合并和空档案恢复时重复嵌套目录的问题。
- **档案读取**：当 `players.json` 路径被目录占用时，避免把档案当空列表或覆盖原内容；仍可查看最近一次成功读取的数据。
- **Structure Finder 清单**：保存失败后保留手动修改，继续编辑只更新被操作字段，并在重试时检测冲突。
- **愿望单订阅**：删除后重建订阅会清除旧未读通知状态，避免旧通知错误确认新订阅。
- **退出兼容**：将 TabTPS 清理移到单人世界断开之后，避免关闭窗口时内置服务器崩溃。为 Chat Patches 8.0.0 的异步首次保存保留对应世界注册表。
- **头颅位置高亮**：保留精确方块轮廓，增加深色描边和随距离补偿大小的外框；显示范围至少 256 格，并随有效视距扩展至最多 512 格。
- **界面主题**：统一设置、诊断、探索和收集列表的蓝灰半透明背景与卡片层级，微调面板纹理透出，主强调色统一为 `#70A1F6`。背景明度小幅提高，标题、正文、警告和选中态保持高对比。
- **性能优化**：优化档案筛选与列表滚动。在 6000 条合成记录的单次同机探针中，筛选 CPU 均值由 56.49 ms 降至 3.61 ms，滚动由 705 μs/帧降至 108 μs/帧，稳定显示由 651 μs/帧降至 72 μs/帧。

## 验证情况

- JDK 25 与项目 Gradle Wrapper 构建成功。
- 档案导入、重试、订阅及状态处理的 100 项自动化断言通过。
- TabTPS / Chat Patches 退出和保存修复在隔离客户端中完成正常退出、直接关闭、重启恢复及切换世界场景验证。
- 1280×720 中文预览完成 15 项断言并生成 13 张截图；640×480 合成档案、头颅位置选择和愿望单页签定向探针通过。
- 性能数据来自合成数据单次对比，未测 GPU 帧时间和磁盘压力；尚未在主实例、在线账户、真实服务器或 ETF / EMF 组合中复核。

详细内容见 [CHANGELOG.md](CHANGELOG.md)。

---

**English summary** — Version 2.2.0 lightly brightens the blue-gray translucent UI surfaces, standardizes the primary accent to `#70A1F6`, and improves archive filtering and list scrolling. It also carries forward the collection archive, failed-checklist, shutdown, and distant skull-location fixes. The UI passed preview-client checks at 1280×720, while the main instance, online accounts, real servers, ETF / EMF combinations, GPU frame time, and disk pressure remain unverified. Back up `config/spark_fix/`, `config/spark_fix.properties`, and referenced screenshots before upgrading.
