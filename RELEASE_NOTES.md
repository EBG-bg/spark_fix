# spark_fix 2.1.11

> 发布文案草稿（2026-12-06），F1/F2 界面收尾已从桌面交付合入并完成最小构建；正式版尚未发布。目标服务器缺失贴图尚未确认解决，功能回归也未执行。完成发布验收后更新验证范围与本段，不能直接把草稿作为已验收公告。

本次更新补充玩家集邮管理、结构探索清单和性能优化，修复异步任务与保存失败时的数据处理，并整合新的前端交付。

玩家详情页的关联依据读取现在显示加载、失败或取消状态，并提供重试；从子页面返回会按当前档案状态重新读取。探索清单显示待保存/失败状态，提供立即保存或重试，并在仍有待写入记录或保存进行中时确认离开。失败的手动修改没有跨世界或重启持久化，提示会明确说明这一点。

## Collect Players

- **别名与搜索**：按服务器设置个人显示名和多个搜索别名，保留真实账号名；修复从玩家档案返回后搜索词暂时不可见的问题。
- **新皮肤提醒**：增加独立“仅新皮肤”订阅，支持忽略、静音和冷却；修复新皮肤被普通上线通知覆盖及冷却漏报，合并再拆分不会丢失已见记录。
- **皮肤合并与多选**：相同图片按像素去重；支持代表图、成员查看和解除分组，保留原图。皮肤合并和完整性列表支持右键按住约 0.35 秒后拖动选择或取消，边缘自动滚动；松开后点击操作按钮才提交。
- **精确集邮**：背包或已打开容器里观察到头颅并取得图片后，只标记对应皮肤；其他皮肤、手动取消和忽略决定保持原状态。玩家主列表批量集邮仍需确认。
- **头颅位置**：查看已观察到的存放位置并选择高亮；标注开箱推测位置，不读取未打开箱子，离线记录不保证仍在原处。
- **档案管理**：完整 ZIP 导入导出、关联撤销、完整性报告与选定修复均已接入；修复前生成输出并备份，写入失败尝试恢复，返回备份、未解决项及未恢复路径。
- **加载与预览**：切服、关闭收集、导入和资源重载时取消旧皮肤读取，共享请求按订阅者独立取消；补齐模型预览与完整性页名称显示，减少重复读盘、解码和 ETF 探测。

## Structure Finder 与兼容修复

- 增加结构探索清单、已探索状态、收藏和备注，支持单独删除已探索结构及恢复；状态独立于临时高亮保存。
- 改进候选筛选、区块快照复用、按需高度层读取、触发块索引及扫描缓存分片和摘要复用。
- 结构历史读失败时保留原文件，新发现另存恢复文件；探索清单的重试会重放失败的手动修改，并报告冲突。
- 修复 REI 快速重连时后台缓存可能等待自身队列的问题；退出时完成已提交快照的依赖与写入。
- 提供物品贴图异常记录、导出、重试与运行指标，便于采集真实客户端证据；**不代表缺失材质已经解决，也不据此归因于 Iris、Sodium 或资源包**。

## 安装与数据

文件名 **`spark_fix-2.1.11.jar`**，无预览版后缀。需要 **Minecraft 26.2 · Fabric Loader 0.19.3+ · Fabric API · Java 25**，仅客户端安装。替换旧 JAR 并保留配置；`owo-lib` 为可选界面依赖，REI、Xaero、ETF / EMF 等功能依赖对应模组。

升级前保留 `config/spark_fix/`、`config/spark_fix.properties` 和引用的合影。Collect Players 完整 ZIP 包含档案与引用合影；结构探索 `.exploration.json`、历史恢复 `.pending` 和扫描分片需单独备份，不属于集邮 ZIP。

探索清单失败的手动修改只在当前世界实例中保留，退出世界前请重试。完整性修复提供运行中回滚、备份和收据，尚不提供进程崩溃后的自动事务重放。原生 DNS/Authlib/代理 HTTP 仅能有界隔离和尽力中断；性能收益尚未实测量化。

## 本次核对范围

2026-12-06 使用 JDK 25 与项目 Gradle Wrapper 执行 `jar sourcesJar --console=plain`，构建成功（JAR 为最新，生成源码包）。安装包的 36 项检查通过：531 个类与编译输出一致、184 份 Java 源码与源码包逐字节一致、双语键和依赖声明正确、没有捆绑自制资源包或用户资料。

本轮没有运行功能自动化测试，没有启动游戏或本地服务器；正式版回归验收尚未完成。真实服务器材质、光影重载、ETF / EMF / FA+ 动画和鼠标操作仍需目标实例验证。遇到问题请附复现步骤、`latest.log` 及诊断导出。

完整说明见 [README.md](README.md)，详细记录见 [CHANGELOG.md](CHANGELOG.md)，剩余工作见 [RELEASE_READINESS_2.1.11.md](RELEASE_READINESS_2.1.11.md)。

**English:** 2.1.11 is an unpublished release draft. It adds collection aliases, new-skin subscriptions, skin grouping, hold-and-drag selection, observed skull locations, archive tools and a structure exploration checklist, with performance and async/persistence fixes. Package/source checks passed; functional regression and in-game verification are incomplete. Two frontend error-state items remain, and the server-specific missing-texture issue is unresolved.
