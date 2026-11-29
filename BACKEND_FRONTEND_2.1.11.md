# 2.1.11 前后端分工

本轮在 2.1.10 正式版之后开发，版本为 2.1.11-dev。只修改核心、状态与接口；界面接线由前端完成。

| 项目 | 后端范围 | 前端范围 |
| --- | --- | --- |
| 缺失贴图诊断 | 当前客户端物品模型、纹理来源、覆盖顺序、重载前后快照、诊断导出 | 查看诊断及导出入口 |
| 错误与重试 | 区分历史空结果与错误、皮肤获取状态、单项重试、过期请求隔离 | 加载、空态、错误、重试提示 |
| 档案备份迁移 | 完整 ZIP、引用合影、导入预览、冲突保留、迁移前自动备份 | 文件选择、冲突预览、确认入口 |
| 关联与撤销 | 关联依据、显式解除保持独立、批量集邮与手动关联撤销 | 依据展示、撤销入口 |
| 统一反馈 | 操作状态契约、设置生效时机与保存结果 | 统一反馈样式、交互与文案 |
| 大档案性能 | 耗时与队列指标、历史重复请求合并、缓存统计、失效任务隔离 | 性能指标展示与按需刷新 |

## 当前交付

- 基线：2.1.10 正式版；本地开发分支：codex/backend-improvements-2.1.11。
- 下列后端与共用接口已实现。现有界面、配色、排版、按钮位置、动效未改；新增入口及反馈由前端接入。
- 开发产物：build/libs/spark_fix-2.1.11-dev.jar。使用 JDK 25、项目 Gradle Wrapper 的 jar 任务构建；不运行自动化测试，不启动游戏或本地服务器，不发布。
- 目标服务器贴图缺失的根因仍需实际现场诊断。此次交付增加证据采集，不能把编译通过、钩子接入或某张粒子纹理正常当成画面正常。
- 最终构建记录、产物大小与 SHA256：[BUILD.md](_analysis/backend-2.1.11-2026-11-28/BUILD.md)。

所有 Java 路径未写全时，均相对 src/client/java/dev/codex/spark_fix/。
Collect Players 相关接口保持现有包内可见性；前端同包调用，未改变旧接口签名。
除单独标注外，从 Minecraft 客户端线程调用，Future 的界面更新统一经 client.execute(...)。
关闭界面可丢弃自己的 Future；已经提交的写入仍会完成，不能把取消等待当作撤销。

## 1. 贴图现场诊断：后端已实现，前端待入口

文件：ItemTextureDiagnostics.java；Mixin：mixin/client/ItemTextureDiagnosticMixin.java、
ItemDiagnosticStateAccessor.java、ItemDiagnosticLayerAccessor.java。

- ItemTextureDiagnostics.snapshot() → Snapshot：不可变诊断快照。
- ItemTextureDiagnostics.export(Path destination) → CompletableFuture<Path>：写入用户指定的新 JSON 文件，不覆盖已有文件；同时只允许一个导出。
- BackendOperations.state("diagnostic.export") → State：查询导出状态，失败可选择新路径重试。
- 当前补丁监视的一键复制诊断已自动附带采样数量、缺失 sprite 数量及耗时摘要，不必等新页面接线。

自动记录真实物品解析结果：物品 ID、ITEM_MODEL、CUSTOM_MODEL_DATA 哈希、显示场景、实际模型实现类、
图层数、四边形使用的 sprite/图集、缺失占位纹理、特殊渲染器类型、物品定义资源的选中包与覆盖栈。
保留最近一次资源重载之前的快照，并对重载后重新观察到的同键物品比较变化。
NOT_REOBSERVED 只表示还没重新看到该物品，不能标成贴图丢失。

采样有界：最近 512 个物品/模型/场景/变体组合，每秒最多 32 次采样，同组合两秒内不重复；
每条最多 128 图层、4096 个四边形、64 个独立 sprite，超出时 truncated=true。
particleSample 仅为一个粒子材质样本；directPngCandidate 是按 sprite 名推导的 PNG 查询，图集源可能重映射，
因此同时记录 atlasDefinition，不能把候选 PNG 不存在直接归因为材质丢失。
特殊渲染器内部材质、光影和最终 GPU 输出未被验证。
诊断仅包含资源标识、版本和性能数据，不导出玩家档案、服务器地址、物品 NBT 或认证 URL。

前端：增加快照/差异/导出入口，显示采样范围及未重新观察的状态，失败显示错误码，不自动归咎于某个渲染模组。

## 2. 历史与皮肤状态：后端已实现，详情页反馈待接

文件：CollectPlayers.java、CollectedPlayerStore.java、CollectedSkinDownload.java、SkinFetchException.java。

| 方法 | 入参 / 返回 | 前端语义 |
| --- | --- | --- |
| history(serverKey, player) | String、Player → Future<List<Entry>> | 成功空列表才是空历史；失败保留异常 |
| historyState(serverKey, playerKey) | 两个 String → BackendOperations.State | loading/error/empty 的查询入口 |
| retryHistory(serverKey, player) | 同 history | 清除历史缓存后重读；仍有请求进行时复用该请求 |
| skinStatus(playerKey) | String → SkinStatus | phase、originalAvailable、errorCode、retryAtMillis |
| retrySkin(client, serverKey, playerKey) | Minecraft、两个 String → boolean | true 已入队；false 表示当前不可重试或已在下载 |

SkinPhase：NAME_ONLY / AVATAR_ONLY / QUEUED / DOWNLOADING / READY / FAILED。
FAILED 不删除已有皮肤或头像；originalAvailable 表示仍有可用原图。
合并行会查询所属头颅的下载状态，重试时也包含已知头颅来源。
离线且本次运行没有记录头颅来源时，不能凭名字猜皮肤站地址；重新遇到头颅后才可获取。

常见下载错误码：SKIN_NOT_FOUND、SKIN_ACCESS_DENIED、SKIN_RATE_LIMITED、SKIN_HOST_UNAVAILABLE、
SKIN_HTTP_REJECTED、SKIN_DNS_FAILED、SKIN_TIMEOUT、SKIN_SOURCE_UNAVAILABLE、SKIN_SAVE_FAILED。
其他异常保留类名码。HTTP Retry-After 支持秒数和日期，使用两分钟至一天的重试间隔；
限流期间手动重试返回 false，其余错误允许主动重试。
相同第三方 URI 的并发下载合并；不增加皮肤站预设、不传递认证凭据。

同一历史请求合并，缓存最多 32 个档案、五秒；写入皮肤/标记、关联、切服、导入后失效。
切服、断线、禁用、资源重载后的旧皮肤任务不发布新状态或提交过期下载。
历史结果在回到客户端线程时再次检查选服代次，过期以 CANCELLED 结束。

前端必须修改 CollectPlayerDetailsScreen.requestSkinHistory() 的失败分支：
不能继续把异常转换为空历史。旧签名仍可编译，但新的错误展示和重试按钮尚未接线。

## 3. 完整备份与迁移：后端已实现，前端待选择/确认流程

文件：CollectPlayers.java、CollectionArchiveTransfer.java、CollectionFiles.java、
CollectedPlayerStore.java、CollectedServerIndex.java。

| CollectPlayers 方法 | 返回类型 | 用途 |
| --- | --- | --- |
| exportCollection(Path destination) | Future<Exported> | 完整 ZIP；file/files/bytes/missingPhotos |
| previewImport(Path archive) | Future<ImportPreview> | token/files/bytes/conflicts/missingPhotos |
| importCollection(Minecraft client, String token) | Future<Imported> | backup/files/conflicts |
| discardImportPreview() | Future<Void> | 清理当前预览的私有临时目录 |

操作键分别是 collection.export、collection.import_preview、collection.import、collection.import_discard。
ZIP 格式 1：manifest.json + collected/ 完整目录 + photos/ 引用合影；manifest 逐文件记录长度、SHA256 和修改时间。
引用包含当前档案、保留的导入原始档案以及撤销记录中的合影，不会打包整个 screenshots 目录。
原来就缺失的合影通过 missingPhotos 返回，不生成替代图片。

导入规则：

1. 检查格式、摘要、大小、重名项和路径；不接受路径穿越、符号链接、大小写冲突。
   单文件最多 64 MiB、总数据最多 4 GiB、十万文件、目录深度最多 32。
2. 预览在 config/spark_fix/collection-backups/work-*/ 中完成，不修改当前 collected。
   预览令牌只对本次运行有效，新预览替换旧令牌。
3. 服务器映射/别名冲突保留本地绑定；同玩家保留本地集邮、忽略、备注、合影、独立关联、回收状态和单皮肤标记。
   导入的原始冲突记录另存 import-original-*.json，冲突纪念头像保留在 import-original-images/。
   导入原图、历史和其他素材保留在 collected/imports/<唯一目录>/，不覆盖本地素材。
4. 同名不同内容的合影按内容摘要改名，引用同步更新；已有本地引用不改。
5. 确认前复核当前完整资料指纹与照片目标；预览后资料发生变化返回 ARCHIVE_PREVIEW_STALE，
   必须重新预览。已有提交不会为适配旧预览而回滚。
6. 应用前自动生成 before-import-*.zip（含合影），再以同卷目录切换提交。
   原 collected 目录另外保留为 collection-backups/before-*。
   collection-import-recovery.json 记录中断恢复；首次读写前恢复，避免把中断的目录切换误认为空库。
   已提交成功后的临时清理失败仅记录日志，不把导入伪装成失败。

Conflict 是 kind/identity/resolution，常见 kind 为 SERVER_ALIAS、PLAYER、STAMP_PORTRAIT、PHOTO；
resolution 为固定“保留本地”策略或 RENAME_IMPORTED:<新文件名>。
当前版本提供预览与保留两份，没有“强制覆盖本地”或逐项改选策略接口。
备份与旧目录不会自动删除；预览清理仅处理本次自行创建的 work 目录。
符号链接形式的真实档案需先整理为普通文件后打包；服务器“地址别名”不受此限制。

前端：文件选择 → 显示冲突/缺失合影 → 用户确认 token → 应用 → 刷新服务器列表。
失败保留当前页面和错误码，STALE/EXPIRED 重新预览，其他错误允许修复路径/权限后重试。

## 4. 关联依据与撤销：后端已实现，前端待展示

- CollectPlayers.linkEvidence(String serverKey, String playerKey) → Future<LinkEvidence>。
  字段：reason/targetKey/playerName/linked/needsReview/canLink。
  reason：UUID_IDENTITY、UNIQUE_NAME、MANUAL、SEPARATED、AMBIGUOUS、OCCUPIED、NO_MATCH、NOT_A_HEAD、DELETED。
  UUID_IDENTITY 表示以 UUID 建立单份档案，不代表额外证实曾有两份档案合并。
- 原 needsHeadLinkReview(Player) 和 headLinkTarget(Player) 保持原义；
  同服唯一同名继续自动关联，显式解除保持独立；详情页仍允许手动重连。
- CollectPlayers.undoActions(String serverKey) → Future<List<UndoAction>>；
  UndoAction：token/kind/atMillis/players/available/errorCode。
- CollectPlayers.undoAction(Minecraft client, String serverKey, String token) → Future<Void>。
  原容器批量集邮和手动关联/解除操作已自动保存最近 20 条撤销记录到服务器目录的 undo.json。
  撤销保留新观察到的名称、TAB 样式和容器信息；相关决策或回收状态后来改变时返回 UNDO_CONFLICT，不覆盖新改动。
  撤销批量集邮保留备注/合影，并写入新的取消决定，防止旧关联目录把已取消的勾选恢复。
- CollectPlayers.serverLinkUndo() → Future<LinkUndoAction|null>；
  CollectPlayers.undoServerLink(Minecraft client, String token) → Future<Void>。
  服务器链接保留最近一次 undo；地址表或资料内容在链接后变化时不可撤销，防止新数据被分错服。
  该检查需要后台读取资料，前端按需调用，不要每帧请求。
- 操作键：collection.link_evidence:<服>/<玩家>、collection.undo_list、collection.undo、
  collection.link_server、collection.server_undo_state、collection.server_undo、collection.container_stamps。
  撤销提交成功后内部会刷新档案；前端同时刷新撤销列表。

## 5. 共用状态与设置契约

文件：BackendOperations.java、SettingsContract.java。

- BackendOperations.state(String key) → State(request, phase, errorCode, startedAt, finishedAt)。
- Phase：IDLE / RUNNING / SUCCEEDED / EMPTY / FAILED / CANCELLED；loading()、retryable() 供前端查询。
- 状态是本次运行的最近操作结果，最多保留 256 项；请求号阻止旧请求覆盖新状态。
  errorCode 不包含异常中的本机路径或下载 URL。错误的完整原因写本地日志。
- SettingsContract.modules() → List<Module(id, application, configured, active, dependencyPresent)>；
  Module.pendingRestart() 表示依赖存在且配置值与运行值不同。
- SettingsContract.application(String setting) → IMMEDIATE / RESTART；未知键抛 IllegalArgumentException，不能默认猜立即生效。
  adofaigo/REI Bridge/Litematica/Structure Finder 总开关需要重启；
  collect_players、原图显示、REI 捕获、延迟、滚速、扫描线程、相似度、暂停即时生效。
  子功能仍须满足主模块已启动/依赖已安装；REI 开关继续调用已有 applyCaptureState()。
- 已接入状态的保存键：settings.save、settings.rei.save、settings.printer.save、settings.litematica.save、
  settings.structure_pause.save；已有回滚、失败返回和保存语义保持不变。
  StructureFinder.retryPauseSave() → boolean 可重试当前暂停状态的落盘。
- 玩家修改与回收键：collection.player:<服>/<玩家>、collection.recycle:<服>/<玩家>。
  原 stampPending/stampFailed/recycleFailed 接口可继续使用。

前端统一成功/失败/加载反馈及重启提示，不重复维护一份设置生效时机表。

## 6. 性能与缓存

RuntimeMetrics.snapshot() → Snapshot(timings, gauges)，不可变、无玩家信息。
Timing：count/failures/averageMillis/maximumMillis/lastMillis；单位毫秒。
记录客户端收集/结构扫描耗时、磁盘排队/执行耗时、皮肤/头颅获取、下载与同 URI 等待、贴图诊断采样耗时。
每秒刷新档案数量、下载任务/磁盘队列/待处理皮肤、预览/原图/合影缓存项数和正在加载的纹理数；
没有逐帧扫描整份档案来刷新指标。
结构扫描显示 active_jobs/snapshots/worker_threads。缓存统计为条目数，不冒充 GPU 显存测量。
本轮没有跑性能基准，不宣称固定百分比的性能提升。

前端：按需打开性能面板，以低频率取快照；不要每帧触发磁盘查询、导出或目录扫描。

## 前端文案与交接边界

建议新增键前缀：config.spark_fix.operation.*、config.spark_fix.collect.skin_status.*、
config.spark_fix.collect.backup.*、config.spark_fix.collect.import.*、
config.spark_fix.collect.link_reason.*、config.spark_fix.collect.undo.*、
config.spark_fix.diagnostics.texture.*、config.spark_fix.diagnostics.performance.*。
覆盖上述枚举、错误码、冲突策略、重试/取消/空态、文件选择及确认入口。
同步项目当前 zh_cn/en_us；若前端维护第三语言，同步对应文案，不能直接向玩家显示 Java 异常类名。

前端不要覆盖 CollectPlayers/CollectedPlayerStore/CollectedServerIndex 的本轮实现为临时编译桩。
不需要新增主配置字段。新增持久化项是 undo.json、.server-link-undo.json、完整备份/导入目录和恢复标记；
操作状态、诊断快照、性能计数为会话数据。既有 collected 文件与旧调用仍兼容。
