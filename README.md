<div align="center">
  <img src="src/main/resources/assets/spark_fix/banner.png" alt="spark_fix banner" width="460" />
  <h1>spark_fix</h1>
  <p>面向 <strong>Minecraft 26.2 Fabric 客户端</strong> 的兼容修复与实用工具整合模组</p>
  <p>
    <a href="https://github.com/EBG-bg/spark_fix/releases/tag/v2.1.10"><img src="https://img.shields.io/badge/Release-v2.1.10-38bdf8?style=flat-square" alt="Release v2.1.10" /></a>
    <a href="https://github.com/EBG-bg/spark_fix/releases/tag/v2.1.11-preview.1"><img src="https://img.shields.io/badge/Preview-v2.1.11--preview.1-f59e0b?style=flat-square" alt="Preview v2.1.11-preview.1" /></a>
    <img src="https://img.shields.io/badge/Minecraft-26.2%20Fabric-22c55e?style=flat-square" alt="Minecraft 26.2 Fabric" />
    <img src="https://img.shields.io/badge/Java-25-f59e0b?style=flat-square" alt="Java 25" />
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-CC0--1.0-64748b?style=flat-square" alt="License CC0-1.0" /></a>
  </p>
  <p>
    <a href="#install"><strong>⬇️ 下载与安装</strong></a> ·
    <a href="#features">✨ 功能概览</a> ·
    <a href="#integrations">⚙️ 整合功能</a> ·
    <a href="#storage">📁 配置与目录</a> ·
    <a href="#faq">❓ 常见问题</a> ·
    <a href="#build">🛠️ 本地构建</a>
  </p>
</div>

> [!NOTE]
> 本模组源自 `warmaislandfix`，最初用于 [沃玛岛服务器](https://www.warma.fans/mc)。未触发目标问题时尽量保持原版与原模组行为。本页说明 **待发布的 2.1.11**；当前公开稳定版仍为 **2.1.10**，预览版为 **2.1.11-preview.1**，下载以 GitHub Releases 为准。
> 本项目为纯 AI 制作（README 仅做轻度人工调整），作者：**DianBing、Codex**。

> [!WARNING]
> **2.1.11 尚未正式发布。** 详情页关联依据失败/取消反馈与重试、探索清单未保存提示和离页确认已接入并完成 JAR 编译；尚未做功能自动化或游戏内交互回归。目标服务器的缺失贴图问题仍未确认根因或修复效果，见 [发布准备记录](RELEASE_READINESS_2.1.11.md)。升级前请备份 `config/spark_fix/`、`config/spark_fix.properties` 及合影引用的截图。

### 2.1.11 新增内容（待发布）

本地文件名为 **`spark_fix-2.1.11.jar`**，可直接替换旧包。基于已核对的桌面交付和本地修复，增加玩家显示名/搜索别名编辑、独立新皮肤订阅，并修正提醒覆盖、冷却漏报和从详情页返回列表后搜索词不可见的问题。皮肤合并和完整性检查列表支持**按住右键约 0.35 秒后拖动多选**，从已选项开始可连续取消，列表边缘可自动滚动；松开后仍需点击操作按钮提交。

本轮还修复 REI 缓存异步等待、结构历史读取失败保护、探索清单重试和旧皮肤任务取消，补齐桌面交付的模型预览与完整性页改动。完整性修复失败会尝试恢复文件并返回备份及未恢复路径。当前 JAR 已包含 F1/F2 界面收尾；功能验证边界和剩余项见 [发布准备记录](RELEASE_READINESS_2.1.11.md)，发布文案草稿见 [RELEASE_NOTES.md](RELEASE_NOTES.md)。

- **Collect Players**：增加皮肤合并与解除分组、愿望单、头颅位置列表与高亮、档案完整性检查和可选修复入口；补齐备份导入导出、撤销与失败重试反馈。
- **精确集邮**：重复图片按实际像素去重；从已打开容器或背包中观察到头颅并取得对应图片后，自动标记该张皮肤。其他皮肤保持原状态，手动取消或忽略的决定会保留；玩家主列表的批量集邮确认继续独立工作。
- **Structure Finder**：增加结构探索清单、收藏与备注，可单独删除已探索结构并恢复；改进扫描候选筛选、区块快照复用与缓存分片存储。
- **性能与诊断**：减少皮肤历史重复读盘和解码，显示运行指标与物品贴图故障记录。诊断用于收集真实客户端证据，**不代表服务器缺失材质问题已经全部修复**。

<a id="features"></a>
## ✨ 核心修复

所有修复默认按需生效，可在 Mod Menu → `spark_fix 设置` → **补丁监视** 查看各项接入状态，并一键复制诊断信息。

| 分类 | 修复内容 |
| --- | --- |
| 🧩 原版与退出 | 修复关闭单人世界卡死；划船时允许使用物品（含烟花）及方块/实体交互，离船后恢复原版手部状态；退出时清理 TabTPS 遗留线程避免进程驻留。 |
| 🌐 服务器与定位 | 跳过 ALI 在不兼容服务器上的长等待；修复异常路径点更新引起的断连与类型切换遗漏；修正 Player Locator Plus 2.4.0 远距离与正面第三人称定位偏移。 |
| 💬 聊天与编辑 | 修复 Chat Patches 富文本聊天记录保存失败；补全 Axiom 缺失中文并在中文字体加载失败时自动回退。 |
| ⚒️ 配方与渲染 | 恢复 REI 在插件服上的一键配方摆放，修复 REI 26.2.820 本地回退/重载后已解锁配方打不开的问题；修复 Iris 1.11.2 GUI 物品图集深度冲突（不附带资源包）。 |
| 🗺️ 路径点与投影 | 一键删除 Xaero 当前世界/维度的全部自动死亡点与遗迹点；修复三改打印机卡死，并在切换打印机版本时自动按来源分支保留设置。 |

<a id="integrations"></a>
## ⚙️ 可选整合功能

整合功能默认关闭，可在 `spark_fix 设置` → `整合模组设置` 中按需启用（标注「重启后生效」的开关需重启游戏；点击模块卡片可展开子设置）。

| 模块 | 说明 | 入口与特色 |
| --- | --- | --- |
| 🎵 **adofaigo** | 在暂停菜单快速启动 `adofai` | 右键短按精确输入 0–60 秒延迟；**右键长按并横向拖动**快速调节延迟，物品栏上方显示倒计时与窗口检测。 |
| 📖 **REI Recipe Bridge** | 向 REI 补充原版与服务器已解锁配方 | 独立开关控制原版配方 / 自动捕获；已启用桥接时，局内切换自动捕获即时生效，恢复历史无需重连；缓存分段压缩、后台异步恢复，支持「缓存整理」清理无用旧分段。 |
| 📐 **投影设置** | 整合 Litematica 及附属配置面板 | 每行 1–5 张自适应卡片、右键收藏、拖拽排序、多关键词与自定义别名搜索、自制调色板与独立滚轮速度（最高 4×）。 |
| 🧭 **Structure Finder** | 无需种子查找已加载地形中的原版结构 | 暂停菜单入口、50%–100% 相似度、暂停/继续与附近 9×9 补扫、失败区块自动重试、右下角进度条与 Xaero 路径点联动。 |
| 🗂️ **Collect Players** | 收集指定服务器玩家皮肤与头颅（2.1.10 起） | 支持运行时 3D 模型预览（含双层帽层、ETF/EMF 兼容）、单张皮肤独立集邮/忽略标记、拖入图片导入合影、回收站与多服切换；2.1.11 增加别名、新皮肤订阅、愿望单、皮肤合并、位置高亮和完整性检查。 |

<details>
<summary><strong>🗂️ 展开查看 Collect Players 详细用法与目录结构</strong></summary>

1. **选服与收集**：启用后立即生效，可从暂停菜单（Structure Finder 旁头像按钮）打开。顶部切换列表支持查看多服历史档案（离线可看，不切换当前连接）；选服自动拉取公开样本，进服后自动记录 TAB 名单与玩家头颅。
2. **头颅自动关联与解绑**：背包、容器与准星指向的带归属头颅会自动建档；UUID 一致时上线补齐，仅有名称且本服 TAB 存在唯一同名账号时自动关联。在详情页手动「解除关联」后两份档案各自独立保留，列表不再提示「待确认」，但仍可在详情页手动重连。容器首次出现未集邮头颅时会弹窗询问是否全部标记。
3. **3D 预览与单皮肤标记**：详情页与皮肤历史采用运行时 3D 玩家模型预览（可拖动旋转，检测 ETF 特性时优先 ETF，否则允许 EMF / FA+ 动画）。详情页可点击历史入口或按 **H** 查看换肤记录；设置中可关闭「显示皮肤原图（扩展图文件）」仅保留 3D 与纪念头像。在详情页与皮肤历史中可对**每张独立历史皮肤**单独标记「已集邮」或「已忽略」（带角标提示），**不影响主界面玩家的集邮进度与筛选结果**。合并档案中的标记同步到对应皮肤所属的头颅档案，解除关联后保留；取消决定也会保存，合入旧目录不会重新勾回。
4. **备注、合影与回收站**：勾选集邮会冻结当时的纪念头像与日期；支持保存备注、选取 `screenshots/` 截图，或直接向详情页 / 合影选择页**拖入本地图片**自动导入为 PNG。移入回收站后不会在重遇时自动恢复，可随时从回收站还原。
5. **皮肤合并与愿望单（2.1.11）**：详情页与历史页可选择代表皮肤、合并记录、查看成员或解除分组，原图片继续保留；支持右键长按后拖动多选，松开结束选择，再点击合并按钮执行。愿望单可跟踪玩家上线、指定皮肤或新皮肤，支持忽略、静音与冷却设置；独立“仅新皮肤”订阅不会触发普通上线提醒。
6. **头颅位置（2.1.11）**：列表与详情页可查看观察到的存放位置并选择高亮。只记录客户端可见的背包、已打开容器和世界头颅；容器坐标可能来自开箱交互推测，离线记录不保证物品仍在原处。
7. **完整性与迁移（2.1.11）**：支持完整档案 ZIP 导入导出、完整性检查、选定问题修复及部分失败提示。问题列表支持右键长按拖动多选（每批最多 64 项）；修改前生成图片并备份，写入失败会尝试恢复，仍未恢复的路径与本次备份会留在结果中。提示重新扫描时先更新报告再继续修复。缺失合影无法自动重建；进程崩溃后的多文件修复不提供自动事务重放，备份和收据需保留。
8. **目录结构（`config/spark_fix/collected/`）**：
   - `servers.json`：服务器地址、目录映射、地址别名与上次选择（支持整目录复制迁移与链条按钮重连旧档案）。
   - `<服务器目录>/players.json` & `server-icon.png`：玩家索引、集邮/忽略状态（含单皮肤标记）、头颅关联与服务器图标。
   - `<服务器目录>/*.skin.png` / `*.head.png` / `*.tab.png` / `*.skull.*.png` / `*.stamp.png`：自动保存的皮肤原图、3D 预览、TAB 头像与集邮快照。
   - `<服务器目录>/history/<玩家Key>/`：每次换肤的历史原图与预览。
   - `<服务器目录>/meta/` 与 `history/<玩家Key>/meta/`：统一存放 `.skin-model`、`.skull-model`、`.checksum`、`.model` 等不可预览的内部元数据文件。旧版本平铺文件打开时自动整理；同名内容冲突时保留两份并记录日志，读取时校验匹配实际图片，避免丢失资料。
   - `<服务器目录>/skin-merges.json`、`head-locations.json`、`wishlist.json`、`wishlist-events.json`、`skin-sources.json`、`player-aliases.json`：皮肤分组、位置、愿望单、图片来源和个人别名，随完整 collected ZIP 迁移。

</details>

<details>
<summary><strong>🧭 展开查看 Structure Finder 识别规则与缓存说明</strong></summary>

- **扫描策略**：仅读取客户端已加载区块，无需种子、不请求新区块；支持 1–8 个低优先级后台线程（默认最多 2 个），打开 Xaero 地图或设置界面时仍继续扫描。
- **专项识别规则**：
  - **刷怪房 / 地牢**：按中心普通刷怪笼 + 圆石/苔石地板识别四种原版尺寸，墙洞与缺箱不影响。
  - **下界要塞**：支持烈焰人刷怪笼平台与大型桥梁十字路口（固定四向桥臂与分层托底，不随相似度放宽）。
  - **沙漠神殿**：校验蓝陶瓦下 13 格的 3×3 TNT、压力板、支撑砂岩、四向箱子与分层井壁（不随相似度放宽）。
  - **埋藏的宝藏**：校验区块内 `X/Z=9` 箱子位置与下方石材及周围两层 124 格地形（不随相似度放宽）。
  - **踪迹废墟 / 化石**：兼容风化、氧化与矿石覆盖；天然陶瓦层不会单独触发。
- **高亮与缓存**：单组高亮保留 1 小时，最多同时显示 256 组；多片段大型结构按距离约束自动合并。扫描缓存压缩保存在 `config/spark_fix/structure-scan-cache/`（含 `.history.jsonl.gz` 历史记录），无关模组升级不失效。
- **探索清单（2.1.11）**：在 Structure Finder 设置中管理已探索状态、收藏与备注，支持单独删除已探索项及恢复。探索清单独立保存在 `.exploration.json`，不会随高亮到期消失；备份或清理扫描缓存时请保留该文件。手动修改保存失败时请在退出世界前重试；失败草稿只在当前世界实例内保留。

</details>

<details>
<summary><strong>📐 展开查看投影设置与别名包说明</strong></summary>

- 收藏项与其他设置可独立搜索、按分类筛选并各自切换「只看已修改」；宽屏显示分类标签，窄屏自动折叠为下拉菜单。
- 数字输入框在按 Enter、失焦或切回滑条后校验生效，无效值自动恢复原值并提示允许范围；关闭设置页或切换子页时保存，失败时列出未保存项并提供重试。
- 打印机设置按模组来源分支保存至 `config/spark_fix/printer-settings.json`（当前生效值仍写入 `config/litematica-printer.json`）；归档写入失败时保留原主配置，修复目录后可重试。
- 个人别名保存在 `config/spark_fix/常用别名_自定义.json`；可将 [常用别名_默认_蓝图.json](_artifacts/config-presets/2026-09-27/常用别名_默认_蓝图.json) 放入 `config/spark_fix/` 追加搜索词，自制格式见 [别名包说明](_artifacts/config-presets/README.md)。

</details>

<details>
<summary><strong>📝 展开查看 2.1.10 / 2.1.9 更新要点</strong></summary>

**2.1.10**
- 划船允许使用物品（含烟花）及方块/实体交互；修复 Iris 1.11.2 GUI 物品图集深度冲突；修复 REI 26.2.820 本地回退/重载后已解锁配方打不开的问题。
- Structure Finder 暂停状态跨重启保留，补齐结果与打印机配置写入中断保护。
- Adofai 按钮支持右键短按精确输入、长按拖动快速调延迟；统一设置页、档案页、皮肤历史与投影编辑器的视觉与保存失败回滚保护。
- Collect Players 新增运行时 3D 玩家模型预览（含帽层、ETF/EMF 兼容）、「显示皮肤原图」开关、拖入图片导入合影、单张皮肤独立集邮/忽略标记，以及 `meta/` 元数据子目录自动整理；容器发现未集邮头颅先弹窗询问。
- 详情页增加 H 快捷键查看皮肤历史，历史页保存失败可重试；完善 ETF 预览纹理释放、HD 头像采样、档案合并和元数据冲突保护。

完整记录见 [CHANGELOG.md](CHANGELOG.md)。

**2.1.9 公开版**
- 新增「补丁监视」与一键复制诊断；Structure Finder 新增暂停/继续、附近补扫与单区块自动重试。
- REI 历史缓存改为后台异步分批恢复并新增「缓存整理」；投影设置支持「只看已修改」与数字输入校验；补齐各类配置保存保护。

</details>

<a id="install"></a>
## ⬇️ 下载与安装

- **预览版下载（可能存在问题）**：[spark_fix-2.1.11-preview.1.jar](https://github.com/EBG-bg/spark_fix/releases/download/v2.1.11-preview.1/spark_fix-2.1.11-preview.1.jar)
- **稳定版下载**：[spark_fix-2.1.10.jar](https://github.com/EBG-bg/spark_fix/releases/download/v2.1.10/spark_fix-2.1.10.jar) · [GitHub Releases](https://github.com/EBG-bg/spark_fix/releases)
- **2.1.11 待发布**：当前源码构建为 `build/libs/spark_fix-2.1.11.jar`，公开附件尚未上传。
- **环境要求**：**Java 25** · **Minecraft 26.2** · **Fabric Loader `>= 0.19.3`** · 对应版本 **Fabric API**

1. 将 `spark_fix` JAR 放入客户端 `mods/` 目录。
2. 停用旧版 `warmaislandfix`、独立版 `adofaigo` 和 `REI Recipe Bridge`。
3. 按需安装 Mod Menu、REI、Xaero、Litematica / MaLiLib 等目标模组；`owo-lib 0.13.1+26.2` 为可选界面美化依赖，未安装也可使用全部功能。
4. 升级时直接替换 JAR，保留实例 `config/`。跨实例迁移 Collect Players 时复制完整 `config/spark_fix/collected/`；合影还需保留 `screenshots/` 中被引用的图片。

<a id="storage"></a>
## 📁 配置文件一览

| 路径 | 用途 |
| --- | --- |
| `config/spark_fix.properties` | 主开关、整合开关、滚动灵敏度、Collect Players 与 Structure Finder 基础设置 |
| `config/spark_fix/collected/` | Collect Players 各服务器档案、皮肤原图、`history/` 与 `meta/` 元数据 |
| `config/spark_fix/structure-scan-cache/` | Structure Finder 区块扫描完成缓存与历史发现记录 |
| `config/spark_fix/structure-scan-cache/<世界>/<维度>.exploration.json` | 独立保存的结构探索状态、收藏、备注与删除记录；不在 Collect Players ZIP 中 |
| `config/spark_fix/diagnostics/item-texture-faults.json` | 物品贴图异常观察记录 |
| `config/spark_fix/printer-settings.json` | 投影打印机多版本分支配置 |
| `config/spark_fix/常用别名_自定义.json` | 投影设置自定义名称与搜索别名 |

<a id="faq"></a>
## ❓ 常见问题与反馈

<details>
<summary>点击展开常见问题解答（皮肤原图 / skull-model 文件 / 资源包 / 问题反馈）</summary>

1. **Collect Players 还会自动保存皮肤原图吗？为什么旧目录里看到很多 `.skull-model` 文件？**
   会继续自动保存完整皮肤原图（`*.skin.png`、`*.skull.skin.png` 及 `history/` 下的 `*.skin.png`）。`.skull-model` / `.skin-model` / `.checksum` 是记录 3D 模型（Slim/Wide）和完整性的纯文本元数据，无法当作图片预览；新版本已将其统一收进各目录下的 `meta/` 子文件夹，并在读取旧目录时自动整理。
2. **设置里关闭「显示皮肤原图」后，还会保存皮肤原文件吗？**
   会。该开关只控制档案页与皮肤历史界面是否展示平面 UV 展开原图，不影响后台保存原图，也不影响 3D 玩家模型预览。
3. **升级后需要手动禁用旧测试资源包吗？**
   不需要。升级会自动停用早期测试用的 `spark_fix` 外置兼容包，当前版本不附带任何自制资源包。
4. **如何反馈 Bug 或提交建议？**
   提交 Issue 时请注明**模组版本、复现步骤**，并附上完整 `latest.log`、崩溃/断连报告以及补丁监视里的「复制诊断」结果；多人服问题请同时注明服务端与代理类型。

</details>

<a id="build"></a>
## 🛠️ 本地构建

需要 **Java 25**，在项目根目录执行：

```powershell
.\gradlew.bat jar
```

产物位于 `build/libs/spark_fix-2.1.11.jar`。需要源码包时执行 `jar sourcesJar`；编译打包不代表游戏实测或功能回归通过。

## 📄 许可证

本项目基于 [CC0 1.0 Universal](LICENSE) 发布。

## 🌐 English Summary

**2.1.11 is being prepared and has not been released.** It includes skin grouping, wishlist management, aliases, new-skin subscriptions, skull-location highlighting, archive integrity tools, a structure exploration checklist, performance improvements and right-button hold-and-drag selection. Packaging and source consistency checks passed; functional regression and target-server testing remain incomplete. Link-evidence error/retry feedback and an unsaved-checklist warning still need frontend work. The server-specific missing-texture issue has not been confirmed resolved. Version 2.1.10 remains the published stable release; the public preview is 2.1.11-preview.1.

**spark_fix** is a Fabric client compatibility-fix and utility suite for **Minecraft 26.2** (Java 25, Fabric Loader 0.19.3+), evolved from `warmaislandfix`. It fixes vanilla/mod edge cases (singleplayer exit hangs, boat item usage, TabTPS exit threads, ALI stalls, Chat Patches codecs, waypoint/locator bugs, Axiom Chinese labels/fonts, Iris 1.11.2 GUI item atlas depth, REI transfer/fallback, and printer freezes) and bundles optional modules: **adofaigo**, **REI Recipe Bridge**, **Better Litematica Settings**, **Structure Finder**, and **Collect Players** (3D player previews with ETF/EMF compatibility, per-skin stamped/ignored marks, drag-and-drop commemorative photos, and clean `meta/` metadata folders). Released under **CC0-1.0**.
