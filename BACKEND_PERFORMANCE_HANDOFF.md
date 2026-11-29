# 2.1.11 后端性能交接

本轮不修改前端。既有 Collect Players、Structure Finder 和诊断接口签名兼容。

1. `src/client/java/dev/codex/spark_fix/RuntimeMetrics.java` 的 `snapshot(): Snapshot` 保持原签名，无入参；`Snapshot.timings()` 返回 `Map<String, Timing>`，`gauges()` 返回 `Map<String, Long>`。
2. 新耗时键：`structure.snapshot_copy`、`structure.content_signatures`、`structure.material_filter`、`structure.worker_job`、`structure.template_comparison`、`structure.cache_save`、`collection.image_snapshot`；本轮补充 `collection.pixel_hash_decode`、`structure.section_decode`、`structure.trigger_index`。
3. 新计数键：`structure.sections_copied/reused`、`structure.scan_sections_reused`、`structure.anchors_before_filter/after_filter`、`structure.sample_reads`、`structure.candidate_transforms`、`structure.group_filter_rejections`、`structure.group_masks_built`、`structure.cache_shards_written`、`structure.cache_bytes_written`、`collection.image_file_reads`；本轮补充 `collection.pixel_hash_hits`、`structure.sections_deferred`、`structure.trigger_block_reads`、`structure.cache_signature_references`、`structure.cache_unique_signatures`（斜杠分隔项分别是完整键的后缀）。
4. 计数为进程内累计；耗时按任务/批次汇总，线程任务耗时含主动休眠和暂停等待，不能当作纯 CPU 时间；尚未执行的阶段键可能不存在，应显示未采样。
5. 不新增 loading/error/重试协议；读取快照同步返回不可变 Map。现有 `CollectPlayers.retryHistory(String serverKey, Player player): CompletableFuture<List<CollectedSkinHistory.Entry>>` 重试与刷新会同时清空像素哈希缓存；保持现有操作状态/错误反馈接线即可。
6. 前端若展示新指标，可自行补当前项目使用的语言键；无需新增按钮或修改持久化字段。未知指标保持通用显示即可。
7. 扫描缓存同名 `.parts/` 目录的分片新增 v2 摘要字典，兼容读取旧单文件与 v1 分片；导出/清理应连同缓存清单处理整个目录。发现历史继续独立保存，Collect Players 备份格式不变。

最小构建：Gradle Wrapper `jar --console=plain`；按工作区规则不运行自动化测试或本地服务器。规则签名升级仅使旧扫描完成缓存需要重算，不清空发现历史、忽略标记与玩家档案。真实服务器性能与行为待用户实测。
