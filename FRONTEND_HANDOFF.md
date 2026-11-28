# 2.1.10 前后端交接

本分支包含 2026-11-28 桌面交付的前端改动，以及随后完成的 8 项后端修复。版本仍为开发版，未发布。

## 待前端对接

1. `src/client/java/dev/codex/spark_fix/CollectPlayers.java` 新增 `needsHeadLinkReview(CollectedPlayerStore.Player) -> boolean`；`CollectPlayersScreen.Row` 的 `awaitingHeadReview` 应使用此查询。显式 `separate=true`、已关联、自动合并、回收或没有唯一候选时返回 false。当前列表仍使用旧表达式，这一步尚未接线。
2. 同文件 `headLinkTarget(Player) -> Player|null` 保留详情页手动重连语义，显式解除关联后仍能返回候选。详情页不要改用列表查询判断能否重连。
3. `src/client/java/dev/codex/spark_fix/ReiInlineSettings.java` 新增 `applyCaptureState() -> void`，默认调用 `refresh()`；`ReiInlineSettingsImpl.toggleCapture()` 已接通，新入口可复用此契约。
4. `src/client/java/cn/reibridge/recipe/RecipeCaptureStore.java` 新增 `refreshCaptureState() -> void`，非客户端线程调用会排队转交主线程。开启后捕获当前配方书并生成历史显示；关闭后隐藏历史显示、暂停恢复并保留磁盘资料，不需要重连或重载插件。
5. 状态沿用 `loadingProgress()` 的 `loading/restored/total`，读取文件时 `total=-1`，显示生成队列也计入加载状态；无连接时不激活。配置错误使用 `saveFailed()/trySave()`，缓存错误使用 `cacheReadFailed()/cacheWriteFailed()`；`refresh()` 可重新请求显示刷新。
6. 无新增翻译 key、配置或备份字段；前端需同步 README 的关联说明：同服唯一 TAB 同名自动关联，手动解除后仅由用户重新关联。沿用已有加载、错误和空态提示；修改提示时同步项目各语言。

## 已完成的后端修复

- REI 始终注册历史配方动态生成器，局内开启捕获时即时入队，重复重载不会重复挂生成器。
- REI 重载使用主线程发布的不可变配方书快照；关闭持久化捕获时也更新快照，断线和退出时清理。
- HD 皮肤的平面头颅按分辨率采样正面和帽层，兼容 TAB 裁剪输入。
- 手动重新集邮及容器批量勾选继承合并行原有备注和合影，保留原头颅资料以便解除关联。
- 单个不可读目录或符号链接不会中断其他服务器档案发现；根目录访问错误仍上报。
- 补丁监视按可选依赖版本计算预期钩子数，仅安装 Iris 时不再等待 ImmediatelyFast 钩子。
- GUI 物品图集使用线程独立的嵌套深度计数，绘制退出时在 finally 中清理。
- Xaero 路径点和聊天提示使用本地化结构名；查重、删除和清理兼容已有中英文名称。

## 构建状态

使用 JDK 25 和项目 Gradle Wrapper 执行 `gradlew.bat jar --console=plain`，构建成功。
安装包为 `build/libs/spark_fix-2.1.10.jar`，目标 Minecraft 26.2 Fabric。
未运行自动化测试，未启动游戏或本地服务器；前端列表标签待完成上述接线。
