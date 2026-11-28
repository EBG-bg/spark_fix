# 2.1.10 前后端交接

本分支已合入 2026-11-28 桌面交付的 P1–P3 前端修改，并保留本地完成的 8 项后端修复。2.1.10 正在准备发布，README 与 CHANGELOG 文案待维护者修改确认，尚未发布。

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

## 构建状态

使用 JDK 25 和项目 Gradle Wrapper 执行 `gradlew.bat build --console=plain`，构建成功；Gradle `test` 任务为 `NO-SOURCE`。
安装包为 `build/libs/spark_fix-2.1.10.jar`，目标 Minecraft 26.2 Fabric。
另行完成 184 项离线回归断言：49 项 REI 配置读写、69 项配方缓存、5 项配方摆放映射、27 项设置保存恢复，以及 34 项线程绘制状态、HD 头像、合影导入和集邮持久化检查。旧回归脚本已按当前控件与 REI 生命周期更新，检查仅使用隔离目录和模拟宿主。
未启动游戏或本地服务器；不将离线回归视为服务器资源包、光影或实际鼠标操作的实测结果。
