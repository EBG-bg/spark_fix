# Collect Players 别名、新皮肤提醒与性能交接

日期：2026-12-04。开发包：`2.1.11-preview.2-dev`；未推送、未发布。

本轮只修改后端、数据与接口，保留现有界面。原有“新皮肤”开关继续工作；别名编辑/显示/搜索及“仅新皮肤”独立入口需要前端接入。本轮不宣称游戏实测或性能跑分通过。

## 接口速览

以下文件均位于 `src/client/java/dev/codex/spark_fix/`；`collector = CollectPlayers.get()`，从客户端线程调用，Future 回调里的界面操作交给 `minecraft.execute(...)`。

1. `CollectPlayers.java`：`playerNames(String serverKey, Player player) -> CompletableFuture<CollectionAliases.Names>`；`setPlayerNames(String serverKey, Player player, List<String> mainNames, List<String> aliases) -> CompletableFuture<Names>`。
2. `CollectedPlayerStore.View`：`names() -> Names`、`displayName() -> String`、`searchText() -> String`；`CollectPlayers.playerSearch(String query) -> CollectionAliases.Query`，同一次搜索复用 `query.matches(View) -> boolean`。
3. `CollectPlayers.java`：`setNewSkinWish(String serverKey, Player player, boolean enabled, long mutedUntil, long cooldownMillis) -> CompletableFuture<CollectionWishlist.Rule>`。
4. `CollectPlayers.java`：`updateWish(String serverKey, String ruleId, boolean newSkins, boolean enabled, long mutedUntil, long cooldownMillis) -> CompletableFuture<Rule>`；编辑已有规则请按 `Rule.id()` 更新，保留独立订阅类型。
5. `CollectPlayers.java`：`wishlistRevision() -> long` 用于刷新通知；变化后调用既有 `wishlist(serverKey)`，`removeWish(serverKey, ruleId)` / `acknowledgeWish(serverKey, noticeId)` 继续使用。
6. 状态使用 Future 与 `BackendOperations.state("collection.aliases" / "collection.aliases_save" / "collection.wishlist_save")`；失败保留编辑草稿和已保存显示，允许重试；取消代表切服/导入后上下文过期，不显示为空数据。
7. 前端补别名入口、主名称和搜索词标签、独立新皮肤订阅、通知刷新及三语文案；新增 `player-aliases.json` 与扩展 `wishlist.json` 已纳入现有 collected ZIP 与导入校验。

## 别名语义

- 与投影设置相同，分“显示名称”和“搜索别名”两组标签。每组最多 16 个，每个最多 128 个 UTF-16 字符；去掉首尾空白，忽略空白条目，同组及两组之间按去颜色代码和大小写归一后去重。含控制字符或超过限制时拒绝整次保存。
- `Names.mainNames()` / `Names.aliases()` 是不可变列表。两个参数必须非 null，清空时传空列表。主名称为空时 `View.displayName()` 回退真实账号名，只有 UUID 的档案回退档案键；多个主名称用 ` / ` 连接。
- `Player.name()`、UUID、TAB 显示名保持原始身份用途。**不要把别名写回 `Player.name()` 或用作头颅关联证据。** 详情页仍需显示真实账号名，避免只剩个人备注。
- `playerSearch(query)` 支持空格分隔多关键词，所有词都需匹配；搜索范围为真实名、TAB 名、UUID、已关联头颅名、主名称及搜索别名，忽略大小写和原版 `§` 颜色代码。搜索字符串在生成 View 时预先计算，按查询复用 Query，避免每行每帧重新归一化。
- 保存到 `collected/<server>/player-aliases.json`，按稳定玩家 key 隔离。合并行优先玩家自己的别名，没有个人记录时可读取关联头颅的别名；编辑只保存当前行，解除关联后头颅仍保留自己的原设置。
- 清空别名保留空记录，阻止复制/导入的旧档案恢复已删除的别名；本地记录优先于关联目录。恢复回收站档案后仍可读取原别名，回收站内禁止改写。
- 写入成功后更新 `revision()` 并重新获取 `views()`；旧 View 仍是不可变快照。只读失败不会被缓存为空，也不会覆盖损坏文件。
- 错误码：`ALIAS_LIMIT`（每组超过 16 个）、`ALIAS_INVALID`（过长/控制字符/无效值）、`PLAYER_STALE`、`PLAYER_DELETED`，以及既有元数据和文件 I/O 错误。
- 建议文案前缀：`gui.spark_fix.collect_players.alias_*`；主列表与详情页新增编辑入口，搜索改用上述 Query。显示名称如需颜色效果由前端按既有文本组件处理，后端返回原字符串。

## 新皮肤提醒

- 原有 `setWish(..., newSkins, ...)` 签名保留，仍表示玩家上线/指定皮肤及可选新皮肤提醒。`setNewSkinWish` 建立独立规则，`Rule.newSkinsOnly() == true`，**只产生 `NEW_SKIN`，不会产生 `ONLINE`**。
- 新类型规则拥有独立 id。前端不要按 `playerKey + skinKey` 判定两种规则相同；编辑统一改用 `updateWish(..., rule.id(), ...)`，删除仍用规则 id。独立规则的新皮肤开关始终开启，启用/禁用使用 `enabled`。
- 创建、恢复已删除订阅、重新启用或首次开启新皮肤跟踪时，以现有皮肤历史建立基线，不把所有旧皮肤都报告成新发现。
- 真正在线且解析到对应原图的玩家才参加检查；提醒不按名字猜皮肤站。已集邮、忽略或手动取消的对应皮肤不提醒；已忽略玩家和回收站记录不提醒。
- “玩家整份档案已集邮”不阻止该玩家后来出现的新皮肤通知。`NEW_SKIN` 优先于同轮的上线或指定皮肤原因，避免被覆盖成普通上线通知。
- 冷却期内新发现的皮肤进入持久化 `pendingSkins`；冷却到期后玩家在线且仍穿着该皮肤时提醒，或后续再次穿着它时提醒。已换走的皮肤不会被描述成当前穿着；静音/停用时不堆积新提醒。
- `seenSkins` 保留原始皮肤键，比较时才解析合并关系，避免手动合并再解除后把已经看过的皮肤再次当成新皮肤。新皮肤事件 id 绑定规则和皮肤，重复保存重试不重复生成同一事件。
- 队列继续每条规则保留最近一条事件；`pendingSkins` 和 `seenSkins` 分别最多 4096 个。达到已见上限后不继续制造重复的新皮肤提醒。冷却范围仍为 30 秒到 30 天，默认建议 5 分钟。
- `wishlistRevision()` 与玩家列表版本分离。主列表角标和通知页应监听其变化后重新请求 snapshot，避免原界面只在打开页面或点击刷新时更新。不要每帧发起磁盘读取；同时保留定时刷新以更新静音到期等时间状态。
- 建议新文案 `gui.spark_fix.collect_players.wishlist_new_only_*`，错误键补 `WISHLIST_RULE_STALE`。前端已有 `NEW_SKIN` 原因文本可复用；请同步当前语言目录及后续第三语言。

## 性能改动与边界

- 服务器目录映射在索引发布时一次性计算，与地址映射原子发布，避免每张图片查找时重复生成目录、地址散列与临时集合。索引刷新/导入/重新关联后会重建。
- JSON 辅助元数据按文件身份、修改时间、创建时间、大小缓存解析结果；最多 32 个缓存项、2 万个顶层记录、源文件累计大小 8 MiB，5 分钟强制重读。该字节预算不是 Java 堆占用上限；写入、导入及用户刷新会失效。读错误继续上报。
- 相同皮肤属性只解析一次 Base64/JSON，按属性原文缓存 URL 与模型结果；最多 1024 项、累计 512 Ki 个编码字符，不保留图像像素、不持久化缓存，也没有预设皮肤站。
- 每批头颅只观察一次相同 profile、只创建一次相同 owner；保持每个槽位的位置/数量与已有深度预算，继续扫描未变纹理的可用性。
- 容器内容频繁更新时仍检查头颅，但不再同时重复扫描整份 TAB；TAB 维持每 20 个客户端 tick 检查。愿望单样本只遍历在线玩家，不再遍历全部历史候选、排序并拼接整段字符串。
- 一次提醒检查只读取一次档案、关联映射和皮肤分组索引，多条规则复用；玩家行按 key 查找，唯一同名候选预建索引，避免头颅标签对列表做重复全表扫描。位置变化比较不可变数据，去掉整段位置字符串拼接。
- 新运行指标：`collection.profile_cache_hits / profile_decodes`、`collection.sidecar_cache_hits / sidecar_decodes`；阶段耗时 `collection.roster_observation / head_observation`；`collection.head_profiles` 是最近一次头颅观察的不同 profile 数量。
- 未运行基准测试或采样目标实例，不能量化 FPS/CPU 改善。3D 预览/ETF 动画等界面渲染成本仍需前端继续检查；本轮没有修改 Screen、布局、配色、动画或 Mixin。

## 构建

使用项目 Gradle Wrapper 与 JDK 25 执行 `jar --console=plain`，产物 `build/libs/spark_fix-2.1.11-preview.2-dev.jar`。未运行自动化测试，未启动游戏或本地服务器；请在目标实例实测。日志与产物摘要位于 `_analysis/collect-aliases-notifications-2026-12-04/`。
