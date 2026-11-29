# 2.1.11 后端功能交接 · 2026-11-29

本轮承接已同意的 1（贴图留证）、2（愿望单）、4（档案完整性），补入 3（头颅位置）、5（探索清单）、皮肤合并与精确自动集邮。第 6 项服务器偏好不在本轮范围。
保留工作树中既有前端成果，本轮只改功能、持久化与接口。新入口、弹窗、颜色、布局、实际高亮绘制由前端完成。
构建仍是 2.1.11 开发包；公开 README 保持已发布的 2.1.10 说明。本轮没有发布、推送、打标签、运行测试或启动游戏/本地服务器。

## 统一约定

- 下列 Java 文件均位于 `src/client/java/dev/codex/spark_fix/`。Collect Players 接口沿用同包访问，不需要反射。
- `collector = CollectPlayers.get()`，从客户端线程调用入口；所有 Future 的界面更新使用 `client.execute(...)`。
- `serverKey` 必须取当前 `collector.target().key()`；切服/导入后丢弃旧结果。持久化走已有单一磁盘队列，下载/修复准备走皮肤工作线程。
- 通过 Future 与 `BackendOperations.state(operation)` 展示 loading / error。失败不是空列表；取消表示上下文过期。成功写入后再更新勾选/清单，失败保留原显示并允许重试。
- 三语文案按现有语言目录补齐；下文给出建议 key 前缀，不在后端硬编码界面文字。

## 皮肤合并与自动集邮

入口位于 `CollectPlayers.java`：

```java
history(String serverKey, Player player) -> CompletableFuture<List<CollectedSkinHistory.Entry>>
mergeSkins(String serverKey, Player player, String keep, List<String> merge)
    -> CompletableFuture<List<CollectedSkinHistory.Entry>>
skinMergeMembers(String serverKey, Player player, String key)
    -> CompletableFuture<List<CollectedSkinHistory.Entry>>
unmergeSkins(String serverKey, Player player, String key)
    -> CompletableFuture<List<CollectedSkinHistory.Entry>>
```

- 键从 `Entry.markKey()` 取得，不自行拼接。新 `Entry.mergedKey()` 可为空；原六参数构造器仍兼容。`kind/preview/skin/model` 描述实际图片，标记一律按 `markKey()` 查询。
- 原有同 hash 历史合并继续保留；额外按解码后的原图像素、尺寸与模型核对重复。不根据头像看起来相似就合并完整皮肤。已有 PNG 和历史文件全部保留。
- 手动合并以 `keep` 的已有决定优先；未设决定时继承组内已集邮、忽略、已取消的决定。原图、首次发现时间、实际头颅归属保留；解除关联后仍可查到各自素材。
- `skinMergeMembers` 可查看被折叠的原记录；`unmergeSkins` 解除手动分组并保留合并后的标记。完全相同的图片仍自动去重。
- `merge` 至少含一个现存条目，`keep` 也须仍存在。返回列表替换详情页历史，随后刷新档案视图。错误码 `SKIN_MERGE_STALE` 表示重新获取历史后再选；`PLAYER_DELETED` 表示档案已进回收站。
- 操作键：`collection.skin_merge`、`collection.skin_merge_members`、`collection.skin_unmerge`；普通历史沿用 `history:<serverKey>/<playerKey>`。
- 已打开容器、背包、光标所持头颅及有界嵌套容器内的头颅，在原图/头像真正获取后，仅自动设置对应图片的 `SkinMark.STAMPED`。单独看见世界中摆放的头颅不算拥有。
- 未拥有的其他皮肤保持原状态，不继承整位玩家的勾选。显式取消 `CLEARED`、忽略、回收站记录不会被自动扫描重新勾选。旧的整位玩家批量集邮确认流程独立保留。
- 前端待接：多选合并、代表图选择、查看成员/解除分组；建议文案前缀 `gui.spark_fix.collect_players.skin_merge_*`。自动去重、精确自动勾选已接入现有流程，不依赖新增按钮。

## 头颅位置与高亮目标

入口位于 `CollectPlayers.java`，数据类型位于 `CollectedHeadLocations.java`：

```java
headLocations(String serverKey) -> CompletableFuture<List<Sighting>>
selectHeadLocation(String serverKey, String idOrNull) -> CompletableFuture<Sighting>
headHighlightTarget() -> Sighting | null
```

- `Sighting`：`id, playerKey, token, skinKey, place, lastSeen, present`。`skinKey` 可空，表示还没有获得对应图片；`token` 是内部采样关联标识，无需展示。
- `Place`：`scope, kind, dimension, x/y/z, label, slot, count, inferredPosition`。`kind` 为 `INVENTORY / CONTAINER / BLOCK / UNKNOWN_CONTAINER`。嵌套槽位用 `/` 分隔，数量为该槽位观察到的堆叠数。
- 世界头颅坐标来自实际命中方块。容器坐标来自 3 秒内的真实方块交互与随后打开的受支持容器菜单，`inferredPosition=true`；UI 必须标注“开箱交互位置”，不要当成服务器确认的箱子归属。
- 虚拟菜单、远程容器、实体容器或无法关联的菜单返回空坐标。选择仍可保存，但 `headHighlightTarget()` 对未知坐标、不同维度、已断线或清除选择返回 null。
- 选中 `id` 后前端可自行画高亮；传 null 取消。切服会清掉选中目标。`LOCATION_STALE` 表示重新获取位置列表。
- 记录含最后观察时间，不保证离线箱子当前仍有头颅。再次完整观察同一容器会将已移走的项目标为不在场；截断的深层扫描不会把未扫描部分当成已移走。
- 扫描预算 4096 个物品、最多 4 层嵌套；不扫描未打开的箱子，不抓取服务端不可见数据。列表读取不会反复触发整个玩家列表刷新。
- 操作键：`collection.locations / collection.location_select / collection.locations_save`。前端待接位置列表、选择高亮、时间/推测位置提示；建议文案前缀 `gui.spark_fix.collect_players.location_*`。

## 结构探索清单

入口 `StructureFinder.exploration() -> StructureExploration|null`，搭配 `StructureFinder.explorationIdentity() -> String|null`。上下文按服务器/本地世界及维度隔离；持久化不依赖扫描规则版本。

```java
entries(boolean includeDeleted) -> CompletableFuture<List<Entry>>
update(String id, Status status, boolean favorite, String note) -> CompletableFuture<Entry>
deleteExplored(String id) -> CompletableFuture<Entry>
restore(String id) -> CompletableFuture<Entry>
retrySave() -> CompletableFuture<Void>
```

- `Status = UNEXPLORED / EXPLORED`；`Entry` 包含稳定 id、类型、位置、首次发现/更新时间、状态、收藏、备注、删除状态、合并指向、结构片段键。备注最多 320 字符，不含控制字符。
- 新发现自动写入清单；暂停扫描或取消全部结构筛选后仍可读取已有清单。探索状态与一小时高亮过期、`dismissHighlight` 完全独立。
- `deleteExplored(id)` 只删除指定已探索结构。未探索项返回 `STRUCTURE_NOT_EXPLORED`；不清扫描缓存、不批量删除别的地点。保留删除标记，使相同片段重扫不会立即重建记录。
- `entries(true)` 可读删除与被合并的记录；普通清单使用 false。`restore(id)` 恢复用户删除记录；`mergedInto != null` 的历史行保留原备注，不应作为可独立编辑的活动地点。
- 分组根据扫描器确认属于同一组的片段合并；已有探索/收藏状态保留。不是服务端结构 start ID，未来识别出不同证据时可能出现新的条目。
- 换服/换维度后原句柄关闭，操作返回取消；重新取 `exploration()`。操作键：`structure.exploration_load / structure.exploration_save`。
- 前端待接筛选、已探索勾选、收藏/备注、单删/恢复；建议文案前缀 `gui.spark_fix.structure_finder.exploration_*`。

## 愿望单与提醒

`CollectPlayers.java` 接口及 `CollectionWishlist.java` 类型：

```java
wishlist(String serverKey) -> CompletableFuture<Snapshot>
setWish(String serverKey, Player player, String skinKeyOrNull, boolean newSkins,
        boolean enabled, long mutedUntil, long cooldownMillis) -> CompletableFuture<Rule>
removeWish(String serverKey, String ruleId) -> CompletableFuture<Void>
acknowledgeWish(String serverKey, String noticeId) -> CompletableFuture<Void>
```

- 仅对已有档案设规则。`skinKey=null` 跟踪玩家；传具体键跟踪该图片。`newSkins` 订阅新皮肤，创建时先记住现有历史，避免把旧素材全当成刚换肤。
- `enabled=false` 忽略/停用该愿望；`mutedUntil` 是绝对毫秒时间，0 表示不静音。冷却合法范围 30 秒至 30 天，建议 UI 默认 5 分钟。
- `Snapshot.rules` 为可管理规则；`notices` 为尚未确认且未停用/静音的通知。原因 `ONLINE / REQUESTED_SKIN / NEW_SKIN`。前端展示后按通知 id 确认，重复读取不会生成新的通知。
- 每条规则只保留最近一条事件及确认状态，避免无限积累。通知采样只基于当前匹配服务器的真实 TAB；离线服务器状态样本、按名称查询不会触发上线提醒。皮肤尚未解析时不猜测是哪一份。
- 皮肤已有集邮/忽略/取消决定时按精确皮肤键抑制提醒；忽略的玩家、回收站档案不触发新提醒。显式解除的头颅关联不会自动参与该账号提醒。
- 操作键：`collection.wishlist / collection.wishlist_save / collection.wishlist_ack / collection.wishlist_observe`。前端待接订阅、忽略、静音、通知队列；建议文案前缀 `gui.spark_fix.collect_players.wishlist_*`。

## 档案完整性检查与补齐

`CollectPlayers.java` 接口及 `CollectionIntegrity.java` 类型：

```java
inspectCollection(String serverKey) -> CompletableFuture<Report>
repairCollection(String serverKey, String reportToken, Set<String> issueIds,
                 boolean allowNetwork) -> CompletableFuture<RepairResult>
```

- 扫描当前原图、预览、所有关联目录中的历史、成对校验标记及引用合影。只保存姓名/TAB、没有完整皮肤证据的档案不是损坏。
- `Report(token, at, filesChecked, issues)`；`Issue(id, playerKey, relativePath, kind, repairable, requiresDownload)`。空 issues 表示本次检查范围未发现问题，不表示现场渲染已验证。
- 报告保留最近 4 份，有效 15 分钟；每批最多 64 项、准备图片上限 32 MiB。只把 `repairable=true` 的 id 交给修复。
- 本地有可用原图就重建静态双层头颅预览；缺原图只从像素/字节摘要匹配的本地副本，或已确认并持久化的图片来源补齐。不会按玩家名猜正版账号，也没有皮肤站预设。
- 来源 URL 只保留可携带的公开 HTTP(S) 链接，不保留 userinfo/query/fragment；来源绑定原图像素和字节摘要。源站换肤、文件在检查后变化、服务器选择已变都会阻止错误覆盖。显式 Minecraft 代理下不绕过代理联网。
- 下载与解码在皮肤工作线程，应用在磁盘队列；写前复核目标、原图、预览、校验文件与本地供体。坏文件写前保存至该服务器目录的 `repair-backups/<uuid>/`，再原子写入。
- 缺失合影无法凭空恢复，报告不可自动修复。重建的是静态预览，无法离线重建 ETF 动画；已有集邮、忽略、备注、合影引用不改。
- `RepairResult(repaired, unresolved, backup)` 可部分完成；`unresolved` 为 `issueId:错误码`，必须显示，不能仅凭 Future 成功显示“全部修好”。修过文件后重新检查再继续；全未修复可在有效期内重试原报告。
- 关键错误码：`INTEGRITY_REPORT_EXPIRED / INTEGRITY_REPORT_STALE / INTEGRITY_SOURCE_CHANGED / INTEGRITY_NOT_REPAIRABLE / INTEGRITY_BATCH_LIMIT / INTEGRITY_UNSAFE_FILE`。操作键 `collection.integrity_scan / collection.integrity_repair`。
- 前端待接检查报告、可修复项选择、联网确认/进度、部分失败与重新检查；建议文案前缀 `gui.spark_fix.collect_players.integrity_*`。

## 自动贴图故障留证

`TextureFaultJournal.java`：`faults() -> List<Fault>`、`export(Path) -> CompletableFuture<Path>`、`retrySave() -> CompletableFuture<Path>`。

- 现有真实物品模型观察中自动记录 quad 使用 missing sprite，或同键物品资源重载前非空、重载后变空的现象；保留代次、前后物品快照、资源包顺序与相关模组版本。
- 每组合每分钟至多更新一次，最多 48 条、落盘 4 MiB，后台合并保存。单独粒子纹理、未再次观察到的物品、猜测 PNG 路径不存在都不据此判定故障。
- 文件 `config/spark_fix/diagnostics/item-texture-faults.json`。损坏旧日志保留并报告失败；`retrySave` 不会覆盖无法读出的旧日志，需先人工恢复/移开损坏文件再重新启动加载。
- 导出拒绝覆盖已有文件。操作键 `diagnostic.faults.load / diagnostic.faults.save / diagnostic.faults.export`；前端待接证据列表和导出，建议文案前缀 `gui.spark_fix.diagnostics.fault_*`。
- 留证用于分析目标服务器实际问题；这项功能本身不等于已修复缺失贴图，也不把症状自动归因给 Iris、Sodium 或某个资源包。

## 持久化与迁移

- `collected/<server>/skin-merges.json`：按档案存显示分组，原 PNG 保留。
- `head-locations.json`：最后观察位置与不在场标记；`wishlist.json / wishlist-events.json`：规则、禁用/删除和事件确认；`skin-sources.json`：按当前物理目录绑定原图，以及按历史 hash 记录的来源。
- 上述文件参与现有完整 collected ZIP 导出、关联目录发现和导入。导入暂存阶段校验新增元数据；本地决定优先，停用/删除/取消记录不会被旧目录复活。
- 结构清单：`config/spark_fix/structure-scan-cache/<worldHash>/<dimensionHash>.exploration.json`。这是独立结构数据，**不在 Collect Players ZIP 内**；前端若新增全模组备份，应额外包含此文件和诊断日志。别把探索清单当作可随扫描缓存一起删除的临时文件。
- 通用错误码 `COLLECTION_METADATA_LIMIT`（16 MiB / 50000 条）或元数据读取异常必须显示失败，不能静默当作空档案。

## 交付状态

完成最小 `gradlew.bat jar --console=plain` 后交付可安装 JAR；只代表编译打包成功。按工作区默认规则未运行自动化测试，也未验证目标服务器的实际材质与交互画面。
构建日志、SHA256 和本轮实现说明在 `_analysis/backend-features-2026-11-29/`。
