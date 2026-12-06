# spark_fix 2.1.11

> **spark_fix 2.1.11**（2026-12-06，面向 Minecraft 26.2 · Fabric Loader 0.19.3+ · Java 25）。升级前请备份 `config/spark_fix/`、`config/spark_fix.properties` 及合影引用的截图。

本次更新补充玩家集邮管理、结构探索清单与性能优化，修复异步任务及保存失败时的数据处理，并完善详情页与探索清单的交互及错误重试体验。

玩家详情页现在支持**右键皮肤历史缩略图定位本地图片文件**（优先定位完整皮肤 PNG，否则定位历史预览图），同时关联依据读取会明确区分加载、失败与取消状态并提供手动重试，进入子页再返回会自动重读。探索清单会显示待保存或失败状态，提供立即保存或重试，并在仍有待写入记录或保存进行中时弹出离页确认；失败的手动修改不跨世界或重启保留，界面会明确提示。

## Collect Players

- **别名与搜索**：按服务器设置个人显示名和多个搜索别名，保留真实账号名；修复从玩家档案返回后搜索词暂时不可见的问题。
- **新皮肤提醒**：增加独立“仅新皮肤”订阅，支持忽略、静音和冷却；修复新皮肤被普通上线通知覆盖及冷却漏报，合并再拆分不会丢失已见记录。
- **皮肤合并与多选**：相同图片按像素去重；支持代表图、成员查看和解除分组，保留原图。皮肤合并和完整性列表支持右键按住约 0.35 秒后拖动选择或取消，边缘自动滚动；松开后点击操作按钮才提交。
- **皮肤文件定位与关联依据**：右键点击详情页皮肤历史缩略图可在系统文件管理器中定位图片（系统支持 `BROWSE_FILE_DIR` 时直接选中文件，否则打开所在目录；缺失或打开失败时显示提示）。关联依据读取区分加载、失败与取消并支持手动重试，离开详情页进入子页后返回会自动刷新。
- **精确集邮**：背包或已打开容器里观察到头颅并取得图片后，只标记对应皮肤；其他皮肤、手动取消和忽略决定保持原状态。玩家主列表批量集邮仍需确认。
- **头颅位置**：查看已观察到的存放位置并选择高亮；标注开箱推测位置，不读取未打开箱子，离线记录不保证仍在原处。
- **档案管理**：完整 ZIP 导入导出、关联撤销、完整性报告与选定修复均已接入；修复前生成输出并备份，写入失败尝试恢复，返回备份、未解决项及未恢复路径。
- **加载与预览**：切服、关闭收集、导入和资源重载时取消旧皮肤读取，共享请求按订阅者独立取消；完善模型预览与完整性页名称显示，减少重复读盘、解码和 ETF 探测。

## Structure Finder 与兼容修复

- 增加结构探索清单、已探索状态、收藏和备注，支持单独删除已探索结构及恢复；状态独立于临时高亮保存。
- 改进候选筛选、区块快照复用、按需高度层读取、触发块索引及扫描缓存分片和摘要复用。
- 结构历史读失败时保留原文件，新发现另存恢复文件；探索清单的重试会重放失败的手动修改并报告冲突，离页时对未落盘记录或进行中的保存弹出确认。
- 修复 REI 快速重连时后台缓存可能等待自身队列的问题；退出时完成已提交快照的依赖与写入。
- 内置物品贴图异常观察/留证导出与运行指标页面，便于日后排查客户端问题。

## 安装与数据

文件名 **`spark_fix-2.1.11.jar`**，无预览版后缀。需要 **Minecraft 26.2 · Fabric Loader 0.19.3+ · Fabric API · Java 25**，仅客户端安装。替换旧 JAR 并保留配置；`owo-lib` 为可选界面依赖，REI、Xaero、ETF / EMF 等功能依赖对应模组。

升级前保留 `config/spark_fix/`、`config/spark_fix.properties` 和引用的合影。Collect Players 完整 ZIP 包含档案与引用合影；结构探索 `.exploration.json`、历史恢复 `.pending` 和扫描分片需单独备份，不属于集邮 ZIP。

探索清单失败的手动修改只在当前世界实例中保留，退出世界前请重试。完整性修复提供运行中回滚、备份和收据，尚不提供进程崩溃后的自动事务重放。原生 DNS/Authlib/代理 HTTP 仅能有界隔离和尽力中断；性能收益尚未实测量化。

## 构建与已知边界

2026-12-06 使用 JDK 25 与项目 Gradle Wrapper 构建 `spark_fix-2.1.11.jar`（2,041,007 字节，SHA-256 `18E4131C1682176F69B7A5753789CA26FB3F2294A3A37403B537E44F5C21F914`），中英文语言文件（966 键）一致性核对通过，不捆绑自制资源包或用户资料。

本版本未执行全量自动化功能回归；关联依据重试、探索清单离页确认、皮肤历史右键定位文件及 ETF / EMF / FA+ 动画等客户端交互以实际游戏环境体验为准。遇到问题请附复现步骤、`latest.log` 及诊断导出反馈。

完整说明见 [README.md](README.md)，详细记录见 [CHANGELOG.md](CHANGELOG.md)。

**English:** **spark_fix 2.1.11** for Minecraft 26.2 Fabric (Java 25, Fabric Loader 0.19.3+). This release adds collection aliases, new-skin subscriptions, skin grouping, right-button hold-and-drag selection, right-click file reveal for skin history thumbnails, observed skull locations, archive integrity and backup tools, link-evidence error/retry feedback, a structure exploration checklist with unsaved-change warnings and leave confirmation, performance optimizations, and async/persistence fixes. Back up `config/spark_fix/`, `config/spark_fix.properties`, and referenced screenshots before upgrading. Full automated regression and in-game interaction testing were not run; please report issues with steps to reproduce and `latest.log`.
