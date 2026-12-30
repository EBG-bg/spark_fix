# spark_fix 2.2.1

**Minecraft 26.2 · Fabric 客户端 · Java 25+ · 2026-12-30**

现在可以用 **Ctrl+K** 直达设置，在探索清单里跟踪结构，或用一分钟的帧时间记录排查卡顿。相比 2.2.0，本版还减少了进服、结构扫描、打开地图和渲染区块时的重复计算。

[下载运行包](https://github.com/EBG-bg/spark_fix/releases/download/v2.2.1/spark_fix-2.2.1.jar) · [下载源码包](https://github.com/EBG-bg/spark_fix/releases/download/v2.2.1/spark_fix-2.2.1-sources.jar) · [完整更新记录](https://github.com/EBG-bg/spark_fix/blob/v2.2.1/CHANGELOG.md)

**升级前**请备份 `config/spark_fix/`、`config/spark_fix.properties` 和合影引用的截图。将旧版替换为 `spark_fix-2.2.1.jar`，保留原配置。需要 Fabric Loader 0.19.3+ 和对应版本的 Fabric API。

## 🔎 找设置和结构

- 在游戏中按 `Ctrl+K` 搜索功能。聊天和输入文字时不会触发。若其他功能已占用 `K`，可点设置页的放大镜。
- 打开「外观」预览晴空、暮色和星夜，分别调整背景明度、面板透明度与模糊。默认使用暮色。
- 结构查找支持按维度、中英文名称和 ID 筛选。「开局补给」「地下探险」「海上寻宝」会先预览结果，确认后才加入选择。
- 探索清单支持 `Ctrl+F` 搜索名称、坐标和备注。点击「跟踪」即可在游戏中查看方向、水平距离和 Y 坐标。切换维度或退出世界后停止跟踪。

## ⚡ 性能与诊断

- 游戏繁忙时自动减少扫描工作。暂停后停止逐刻巡查区块，恢复时分批核对变化。进度文字会复用排版结果。
- 进入世界时合并绘制进度图中的同色区域，减少复杂界面的遮挡检查。单人世界保存时合并小型压缩数据的写入，跳过内容完全相同的空区块加载记录。
- 针对 Sodium 0.9.2 的区块取色与可见性、Continuity 3.0.1 的叠加纹理、Iris 1.11.4 与 Sodium 0.9.2 组合的光影计算减少重复工作。优化 Xaero 世界地图 1.47.3 的查询与混色，以及小地图 26.6.3 的雷达刷新。
- 按需加载 Flashback 的回放字体，减少 Mod Menu 更新角标的重复查询，以及部分 ModernFix 和 Litematica 版本在启动或进服时的强制内存回收。
- 在「补丁监视」查看补丁状态。进入「贴图与性能」中的「性能与缓存」可录制最长 60 秒的帧间隔，对照慢帧、扫描和档案读写。点击「导出」才会保存本次性能报告。

## 🛠️ 修复与使用体验

- 修复 Multi Key Bindings 1.4.1 与 PatPat 1.3.2 同装时的启动崩溃，切换按键方案时保留自定义组合键。
- 修复 Axiom 6.2.1 和 Flashback 0.43.6 构建字体图集时可能发生的崩溃。Chat Patches 的首次保存保护扩展至 8.0.1，继续支持 8.0.0。
- 补充 Multi Key Bindings、Inventory Essentials 和 Zoomify 的简体中文按键名称。
- 打开大档案、滚动皮肤分组和重试皮肤任务时减少等待。从暂停菜单进入集邮界面时，单人世界保持暂停。

## English

Use **Ctrl+K** to find a setting, **Ctrl+F** to search your exploration checklist, or track a structure in the HUD. Three themes let you adjust brightness, opacity and blur. The performance recorder captures up to 60 seconds of frame times alongside scanning and archive activity.

This release improves chunk rendering, map updates, singleplayer saves and menu responsiveness. It also fixes the Multi Key Bindings 1.4.1 and PatPat 1.3.2 startup conflict, font atlas crashes in Axiom and Flashback, and initial chat history saves in Chat Patches 8.0.1.

Back up your settings, player archives and referenced screenshots before replacing the old JAR. Install the runtime JAR on the client with Fabric API, Fabric Loader 0.19.3+ and Java 25+.
