# 2.1.11 开发交接

## Collect Players 增量（2026-12-04，未发布）

- 本轮接口以 [COLLECT_ALIASES_HANDOFF.md](COLLECT_ALIASES_HANDOFF.md) 为准：个人显示名/搜索别名、独立新皮肤订阅、通知版本号与开销优化。
- 原界面的“新皮肤”提醒逻辑已修复；别名编辑/显示/搜索、仅新皮肤入口及 `wishlistRevision()` 刷新由前端接入。本轮未改 Screen 或样式。
- 本地版本为 `2.1.11-preview.2-dev`，仅最小编译打包；未运行自动化测试，未推送或发布。

## 2.1.11-preview.1 预览交付（2026-11-30）

- 根据桌面 `spark_fix.zip` 核对 16 个功能与界面文件，已与本地内容一致；压缩包 SHA256：`e83d0b10ee3fbcd3f69ae23c4d9b46ad602512c5b87f16555bf497ef749e458a`。
- 已接入皮肤分组、头颅位置与高亮、愿望单、档案完整性、结构探索清单，以及诊断与迁移状态反馈。下方“前端待接”属于此前交接状态，当前代码以本次交付为准。
- 版本号为 `2.1.11-preview.1`，GitHub 以预览版发布并注明可能存在问题；稳定版仍为 2.1.10。仅编译打包与核对安装包，未运行自动化回归或游戏实测。
- 本轮保持后端接口签名；精确参数、状态与数据格式继续参考 `BACKEND_FEATURES_HANDOFF.md`、`BACKEND_FRONTEND_2.1.11.md` 和 `BACKEND_PERFORMANCE_HANDOFF.md`。

## 当前增量功能（2026-11-29）

- 新接口以 [BACKEND_FEATURES_HANDOFF.md](BACKEND_FEATURES_HANDOFF.md) 为准：头颅位置/高亮目标、结构探索单删、皮肤合并、愿望单、档案完整性与自动贴图留证。
- 精确皮肤自动集邮和像素去重已接入后端；其余新入口交前端。皮肤标记使用 `Entry.markKey()`，不要按头像外观或整位玩家勾选推断皮肤归属。
- 构建版本为 2.1.11；只做最小 JAR 打包，未跑测试、未推送发布。下方旧交接与测试记录仅供历史参考。

## 当前后端交付（2026-11-28）

- 工作分支：codex/backend-improvements-2.1.11；版本 2.1.11-dev，以已发布的 2.1.10 为基线。
- 六项后端/共用接口已经实现：现场贴图诊断、历史与下载状态/重试、完整档案迁移、关联依据与撤销、保存/设置契约、性能与请求合并。
- 精确接口、状态流转、错误码、目录格式及前端待办见 [BACKEND_FRONTEND_2.1.11.md](BACKEND_FRONTEND_2.1.11.md)。以该文档为本轮接线依据。
- 旧界面接口保持可编译；本轮没有修改布局、配色或交互组件。前端仍需接详情页错误/重试、迁移预览/确认、关联依据/撤销及诊断展示入口。
- 现有保存、容器批量集邮、关联和资源重载流程已经接入后端状态/撤销/过期任务保护，无需等待新入口才生效。
- 本轮仅执行 Gradle Wrapper jar 最小构建，不运行自动化测试，不启动游戏/本地服务器，不推送或发布。下面 2.1.10 的回归数字不能用于本轮新增代码。

## 历史：2.1.10 前后端交接

## 2.1.10 发布交接（2026-11-28）

- 已基于下方最新桌面交付完成发布候选构建；本轮新增的生产修复仅为 `PrinterConfigPersistence.save(...)` 先保存归档、再替换主配置，归档写入失败时原主文件保持不变，接口签名不变。
- JDK 25 / Gradle Wrapper `build --console=plain` 成功；Gradle `test` 为 `NO-SOURCE`。另行通过 **2,875 项离线回归断言**、结构模板目录检查与 **36 项安装包检查**。本轮未启动游戏或本地服务器；下方“未运行自动化测试”仅描述之前的桌面构建。
- 当前 JAR：`build/libs/spark_fix-2.1.10.jar`，1,566,860 字节，SHA256 `81b85b9cb880bc8ae3101facbd97ebbb1f53ec8117c66a3e4eaad9b729acea51`。
- 用户已确认直接发布；`README.md`、`CHANGELOG.md` 和 `RELEASE_NOTES.md` 已整理为 2.1.10 正式版文案，发布标签为 `v2.1.10`，同时保留以下待办与验证范围说明。
- 前端仍待补齐：`CollectPlayerDetailsScreen.requestSkinHistory()` 读取失败时目前按空历史显示，应区分错误与空态并提供重试。后端 `history(...)` 已通过异常完成返回错误；独立历史页已有失败状态。当前按钮实际位于暂停菜单，文档已统一此入口。
- 完整验收证据：`_analysis/release-2.1.10-2026-11-28/PREPARATION.md`。目标服资源包、光影重载、ETF / FA+ 动画和真实鼠标操作仍需用户在目标实例确认。

## 最新桌面交付构建（2026-11-28，压缩包修改时间 20:07）

- 来源：桌面 `spark_fix.zip`，SHA256 `3f73625ff6642b5041926500c1ffa258eab290f19fce490f607fe837d9bbeaf2`。只合入相对上一份交付新增的 7 个文件改动，保留本地已修复的 REI、HD 采样和档案完整性逻辑。
- 已合入：紧凑详情页历史入口与 H 快捷键、3D 旋转提示、历史标记绘制层与保存失败提示、主设置保存失败回滚、历史元数据批量整理、标记按皮肤归属同步及 ETF 预览释放。
- 合并修正：继续持久化取消决定，保持元数据冲突双份保留与失败可重试；归属读取失败上报保存失败，不当成无归属。ETF 按目标 7.2.7 JAR 的 `etf_skin` 命名空间释放本预览 UUID 的纹理，同时覆盖眨眼/发光纹理。
- 构建：JDK 25，`gradlew.bat jar --console=plain` 成功。产物 `build/libs/spark_fix-2.1.10.jar`，1,566,861 字节，SHA256 `038dc6cdd95930593a6e174700467d927b95337f42ed5e0a9503ad9a3a173b53`。未运行自动化测试、未启动游戏或服务器、未推送或发布。

本轮接口交接：

1. `src/client/java/dev/codex/spark_fix/CollectPlayers.java` 的 `setSkinMark(Minecraft, String, Player, String, SkinMark) -> void` 签名不变，`null` 仍表示取消。
2. `CollectedPlayerStore.java` 将合并行选中皮肤的决定同步到持有该皮肤的原头颅档案，解除关联后保留此次决定；其它皮肤标记不变。此项取代下方上一轮“只覆盖合并行”的语义。
3. `CollectedSkinHistory.ownsSkin(Store, Server, Player, String) -> boolean throws IOException` 仅供磁盘队列内部调用，扫描所有关联目录；读取失败不提交标记。
4. 前端沿用 `stampPending/stampFailed/revision`，失败保留旧值，可点击重试；没有历史时仍为空列表。独立历史页已补失败提示，详情页历史读取错误与空态的区分仍待前端处理。
5. 无新增文案键或备份字段；保留 `players.json` 的 `CLEARED` 决定及现有 `history/`、`meta/`、冲突旧元数据。

以下为上一轮交付与审查记录。

本分支已合入 2026-11-28 桌面 `spark_fix.zip` 的单皮肤标记、历史选择和元数据整理，并保留此前 P1–P3 前端成果与 8 项本地后端修复。首次下载 SHA256 前缀为 `61be69a78ef1bb824`，重新下载为 `7b34814eb92696d1`；已逐字节核对全部 198 个项目文件，内容完全一致。2.1.10 尚未发布，文案和功能继续完善。

## 本轮新功能接口（2026-11-28）

1. `src/client/java/dev/codex/spark_fix/CollectPlayers.java`：`setSkinMark(Minecraft, String serverKey, Player, String skinKey, SkinMark) -> void`；传 `STAMPED` / `IGNORED` 设置标记，传 `null` 取消。
2. `CollectedSkinHistory.java` 的 `Entry.markKey() -> String` 提供稳定图片键；`CollectedPlayerStore.Player.skinMark(String) -> SkinMark|null` 提供显示状态，前端不要直接枚举持久化 map。
3. `CollectedPlayerStore.java` 的 `skinMarks` 保存在 `players.json`；内部 `CLEARED` 保留取消决定，查询仍返回 `null`。旧档案无需转换；备份需保留索引、`history/`、`meta/` 与冲突时留下的旧元数据。
4. 写入继续走单线程磁盘队列：`stampPending(serverKey, playerKey)` 禁用重复操作，成功后由 `revision()/views()` 刷新，失败使用 `stampFailed(playerKey)`，保留已提交旧值并允许重试。
5. 合并行标记覆盖显示但保留原头颅标记，解除关联后恢复各自记录；单皮肤标记不改变玩家主列表集邮/忽略状态。历史缺少原图时 `Entry.skin()` 返回 `null`，同皮肤有完整副本时优先使用完整副本。
6. 新按钮与中英文 key 沿用本轮前端交付，无需新增入口；请补齐独立历史页的标记保存失败提示，以及详情页历史读取失败与真正空态的区分，重试可重新调用原接口。

## 本轮审查与构建

- 已修复：取消标记被旧目录重新合入、合并行修改导致原头颅标记丢失、元数据同名冲突直接删旧文件、整理失败被永久记为已完成，以及不完整历史副本遮住完整皮肤。
- 元数据整理先复制校验后删源；内容冲突保留两份并警告。PNG 校验读取兼容两种位置，模型冲突优先匹配图片。元数据迁移与后台图片校验使用同一同步边界；可选清理失败不会中断新的校验文件提交。
- 本轮仅使用 JDK 25 与项目 Gradle Wrapper 执行 `jar --console=plain`，构建成功；未运行自动化测试，未启动游戏或服务器，未打标签或发布。目标 Minecraft 26.2 Fabric，产物 `build/libs/spark_fix-2.1.10.jar`（1,563,668 字节，SHA256 `6aaf832d71026ace56f4da9bfa85888e51b0254ebf29e245d2ca7da1b68147c2`）；游戏内效果待用户实测。

## 已对接的接口

1. `src/client/java/dev/codex/spark_fix/CollectPlayers.java` 提供 `needsHeadLinkReview(CollectedPlayerStore.Player) -> boolean`；`CollectPlayersScreen.Row.awaitingHeadReview` 已使用此查询。显式 `separate=true`、已关联、自动合并、回收或没有唯一候选时返回 false。保留本地后端实现，未覆盖为云端编译用的临时补充版本。
2. 同文件 `headLinkTarget(Player) -> Player|null` 保留详情页手动重连语义，显式解除关联后仍能返回候选。详情页不要改用列表查询判断能否重连。
3. `src/client/java/dev/codex/spark_fix/ReiInlineSettings.java` 新增 `applyCaptureState() -> void`，默认调用 `refresh()`；`ReiInlineSettingsImpl.toggleCapture()` 已接通，新入口可复用此契约。
4. `src/client/java/cn/reibridge/recipe/RecipeCaptureStore.java` 新增 `refreshCaptureState() -> void`，非客户端线程调用会排队转交主线程。开启后捕获当前配方书并生成历史显示；关闭后隐藏历史显示、暂停恢复并保留磁盘资料，不需要重连或重载插件。
5. 状态沿用 `loadingProgress()` 的 `loading/restored/total`，读取文件时 `total=-1`，显示生成队列也计入加载状态；无连接时不激活。配置错误使用 `saveFailed()/trySave()`，缓存错误使用 `cacheReadFailed()/cacheWriteFailed()`；`refresh()` 可重新请求显示刷新。
6. 本轮对接无新增翻译 key、配置或备份字段；README 已统一说明：同服唯一 TAB 同名自动关联，手动解除后仅由用户重新关联。沿用已有加载、错误和空态提示；修改提示时同步项目各语言。

## 本轮前端交付

- 头颅待确认列表接入独立查询，详情页继续允许手动重连。
- 主设置收藏筛选、全局滚动速度、补丁监视筛选与 adofaigo 长按调节延迟，保存失败时恢复原值。
- adofaigo 长按转拖动保留最初按下的位置和延迟，避免起点跳位。
- 合影导入按实际图像读取器判断格式，在解码前限制单边与总像素，并清理过期的导入状态；失败时保留原合影。
- README 统一关联语义、原图显示、合影导入及 REI 局内开关说明。

## 已完成的后端修复

- REI 始终注册历史配方动态生成器，局内开启捕获时即时入队，重复重载不会重复挂生成器。
- REI 重载使用主线程发布的不可变配方书快照；关闭持久化捕获时也更新快照，断线和退出时清理。
- HD 皮肤的平面头颅按分辨率采样正面和帽层，兼容 TAB 裁剪输入。
- 手动重新集邮及容器批量勾选继承合并行原有备注和合影，保留原头颅资料以便解除关联。
- 单个不可读目录或符号链接不会中断其他服务器档案发现；根目录访问错误仍上报。
- 补丁监视按可选依赖版本计算预期钩子数，仅安装 Iris 时不再等待 ImmediatelyFast 钩子。
- GUI 物品图集使用线程独立的嵌套深度计数，绘制退出时在 finally 中清理。
- Xaero 路径点和聊天提示使用本地化结构名；查重、删除和清理兼容已有中英文名称。

## 上一轮验证记录（本轮未重复执行）

使用 JDK 25 和项目 Gradle Wrapper 执行 `gradlew.bat build --console=plain`，构建成功；Gradle `test` 任务为 `NO-SOURCE`。
安装包为 `build/libs/spark_fix-2.1.10.jar`，目标 Minecraft 26.2 Fabric。
另行完成 184 项离线回归断言：49 项 REI 配置读写、69 项配方缓存、5 项配方摆放映射、27 项设置保存恢复，以及 34 项线程绘制状态、HD 头像、合影导入和集邮持久化检查。旧回归脚本已按当前控件与 REI 生命周期更新，检查仅使用隔离目录和模拟宿主。
未启动游戏或本地服务器；不将离线回归视为服务器资源包、光影或实际鼠标操作的实测结果。
