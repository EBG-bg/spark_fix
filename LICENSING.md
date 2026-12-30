# SparkFix 许可范围 / Licensing

从 **2.1.13** 起，按功能归属划分 SparkFix 自有代码的许可。判断一项修复的许可时，先看出现问题的功能由谁提供。两项许可分别适用于对应部分，不能任选一项用于整个项目。

| 许可 | 适用范围 | 示例 |
| --- | --- | --- |
| [MIT](LICENSE-MIT) | SparkFix 自有功能、整合实现与配套工具的开发和维护，含新增、优化、重构、缺陷修复及兼容适配 | Collect Players 的档案导入导出、读取、愿望单和头颅高亮，Structure Finder 的探索清单和 Xaero 联动，REI Recipe Bridge 的配方缓存，投影设置和诊断工具 |
| [CC0-1.0](LICENSE) | 专门修复 Minecraft 原版或其他独立模组自身缺陷、兼容问题的补丁 | 原版世界加载进度图、界面图层检查、路径点更新和单人世界退出，TabTPS 退出、Chat Patches 保存、Player Locator Plus 投影、REI 配方摆放及打印机扫描补丁 |

例如，修复 SparkFix 自己的配方桥接缓存用 MIT。修复 REI 自己的配方摆放用 CC0-1.0。调用其他模组、使用 Mixin 或把改动写成“修复”均不改变归属。

## 源码与分发

- Java 文件头的 `SPDX-License-Identifier` 标明文件范围。混合实现优先拆分。保留在同一文件时，`SPDX-SnippetBegin` 与 `SPDX-SnippetEnd` 之间的标识仅适用于该段。例如 `SparkFixClient.java` 的注册逻辑用 MIT，TabTPS 退出清理用 CC0-1.0。
- 自有配置、语言文件和其他配套资源按对应功能划分。公共设置、构建和诊断工具属于 SparkFix 自有功能。2.1.12 及以前已发布的源码与资源保留原许可；后续新增或更新的非注释型文件以同目录 `.license` 侧车文件注明 SPDX 和版权。上游及第三方代码、素材和工具保留原声明，包括 adofaigo 的 CC0-1.0 原始代码和 REI Recipe Bridge 的 MIT 原始代码。
- 本说明澄清 2026-12-06 制定的范围，**不追溯改变 2.1.12 及更早版本的许可**。已经按 CC0 公开的内容继续可按 CC0 使用，包括后续版本中沿用的部分。新增的 MIT 标识仅约束本项目在该范围内以 MIT 提供的贡献。
- 运行包和源码包均附带 `LICENSE_spark_fix_MIT`、`LICENSE_spark_fix` 和 `LICENSING_spark_fix.md`。分发 MIT 授权内容的副本或实质部分时，请保留相应的版权和许可声明。

## English

Starting with **2.1.13**, each license applies to its own parts of SparkFix. **MIT** covers SparkFix features, integrations, shared tooling and their maintenance, including fixes, refactoring and compatibility work. **CC0-1.0** covers patches that correct defects or incompatibilities in vanilla Minecraft or other independent mods. For example, fixing the SparkFix recipe bridge cache falls under MIT. Patches for vanilla Minecraft's world loading grid and GUI layer checks, as well as REI's own recipe transfer, fall under CC0-1.0.

Java files carry SPDX license identifiers. Marked snippets have their own scope within a file. Non-commentable resources use adjacent `.license` sidecar files. Both JARs include the terms and this scope guide. Retain the copyright and permission notices when distributing copies or substantial portions of MIT-licensed material.

This clarifies the policy dated 2026-12-06. Releases through **2.1.12**, previously published CC0 material including reused portions, and upstream code and assets retain their original terms. Those include adofaigo (CC0-1.0) and REI Recipe Bridge (MIT).
