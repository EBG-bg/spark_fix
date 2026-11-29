# spark_fix 2.1.11 预览版 1

> [!WARNING]
> **这是预览版，可能存在功能、界面、兼容性及数据处理问题。** 本次根据新交付压缩包构建，仅完成编译打包与安装包核对，尚未运行自动化回归或目标服务器实测。升级前请备份 `config/spark_fix/`、`config/spark_fix.properties` 及合影引用的截图；需要稳定使用可继续使用 2.1.10。

## 新增与改进

- **皮肤合并与精确集邮**：相同图片自动去重，支持手动合并、选择代表图、查看成员与解除分组，保留原图；背包或已打开容器中观察到的头颅会在获取对应图片后自动标记该张皮肤，其他皮肤与手动取消、忽略决定保持原状态。玩家主列表的批量集邮仍需确认。
- **头颅位置与高亮**：查看已观察到的存放位置并选择高亮，区分真实命中与开箱推测位置；不读取未打开箱子，离线记录不保证物品仍在原处。
- **愿望单**：跟踪玩家上线、指定皮肤或新皮肤，提供通知列表、忽略、静音及冷却设置。
- **档案管理**：接入完整 ZIP 导入导出、关联撤销、完整性检查与选定修复；失败可重试，修复会保留备份并列出未解决项目。
- **结构探索清单**：支持已探索状态、收藏与备注，可单独删除已探索结构并恢复；探索记录独立于临时高亮保存。
- **性能优化**：减少皮肤历史重复读盘和解码，改进区块快照复用、候选筛选、触发块索引及缓存分片与摘要去重。
- **贴图诊断**：接入异常记录、导出、重试与运行指标。用于分析目标服务器实际问题，**不代表缺失贴图已经全部修复**。

## 下载与安装

安装附件 **`spark_fix-2.1.11-preview.1.jar`**。需要 **Minecraft 26.2 · Fabric Loader 0.19.3+ · Fabric API · Java 25**，仅安装在客户端。

替换旧的 `spark_fix` JAR，保留配置。`owo-lib` 为可选界面依赖；REI、Xaero、ETF / EMF 等功能需要相应模组。Collect Players 从暂停菜单中 Structure Finder 旁的头像按钮进入。

Collect Players ZIP 包含集邮档案和对应迁移资料；结构探索清单位于 `config/spark_fix/structure-scan-cache/` 下的 `.exploration.json`，不在集邮 ZIP 中，请单独保留。

## 验证与反馈

本次只完成 Gradle Wrapper JAR 构建、安装包元数据及打包内容核对，**没有运行自动化测试，也没有启动游戏或本地服务器**。服务器资源包材质、光影重载、ETF / EMF / FA+ 动画、实际操作与迁移效果仍需在目标实例验证。

遇到问题请附上复现步骤、`latest.log`，以及补丁监视或贴图诊断导出的信息。

完整说明见 [README.md](https://github.com/EBG-bg/spark_fix/blob/v2.1.11-preview.1/README.md)，详细改动见 [CHANGELOG.md](https://github.com/EBG-bg/spark_fix/blob/v2.1.11-preview.1/CHANGELOG.md)。

**English:** This is a **2.1.11-preview.1 prerelease and may contain bugs**. It includes the new frontend delivery, collection management, skin grouping, skull-location highlighting, a structure exploration checklist, and performance/diagnostic improvements. Only compilation, packaging and package metadata were checked; automated regression and in-game testing were not run. Back up your data before trying it. Version 2.1.10 remains the stable release.
