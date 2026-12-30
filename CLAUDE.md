# HelperBot（Fabric 服务端机器人模组）

每次会话自动加载，只放必须记住的几条和“去哪看”。规矩的全文、原因和例子在 `docs/core/DEV_GUIDELINES.md`，以那份为准；改规矩改那份，这里不展开。东西在哪、问哪个类，写在 `docs/core/ARCHITECTURE.md`。

## 每次都要守

1. **跟玩家说话一律用中文**，包括总结、汇报和最后一句。代码注释和提交说明用英文。
2. **动代码之前，两份都要看**：先读 `docs/core/DEV_GUIDELINES.md`（怎么做），再看 `docs/core/ARCHITECTURE.md` 的“每件事只问谁”（已经有的别自己另写）。
3. 查 bug：先量、先讲原因和打算怎么改，等玩家同意再动手。没量过的说“推测”。
4. 吃内存的测试（实测、加大堆内存）先问玩家。推送由玩家自己来。
5. 草稿、测试服、临时脚本都放项目里的 `work/`（不进 git），别放到电脑别处；测试世界跑完就删。
6. 自己的记忆笔记跟文档有冲突，优先听文档的，除非文档明显错得离谱。

## 去哪看

| 想知道 | 看 |
|---|---|
| 哪个类管什么、每件事只问谁 | `docs/core/ARCHITECTURE.md` |
| 为什么这样设计 | `docs/design/DESIGN.md` |
| 还没修的 bug | `docs/bugs/BUGS.md` |
| 已知、不用修的 bug（有意的，或者不影响的） | `docs/bugs/BUGS_KNOWN.md` |
| 修好的 bug（按日期、编号搜，不用整份读） | `docs/bugs/BUGS_FIXED.md` |
| 怎么搭测试场景（教程、现成的工具） | `docs/tests/SCENES.md` |
| 每个测试场景的来历 | `docs/tests/REGRESSION_TESTS.md` |
| 哪个场景会偶尔挂、场景自己的毛病 | `docs/tests/SCENE_ISSUES.md` |
| 待做的优化和新动作 | `docs/plans/PERF_BACKLOG.md` |
| 水下搜索撞上限，查到哪了 | `docs/bugs/SWIM_LIMIT_2026-12-09.md` |
| 试过没留的原型、调试工具 | `docs/archive/ARCHIVE.md` |
| 正在做的从底往上整理，做到哪一步（临时，做完归档，这行也删） | `docs/plans/REWORK_2026-12.md` |
| 几个太胖的脚本打算怎么拆（临时，做完归档，这行也删） | `docs/plans/SPLIT_PLAN_2026-12.md` |
| 真实世界实测怎么跑 | `docs/tests/SOAK_FOR_AI.md` |
| 万物互联（文档里叫“统一比价”）打算怎么做，还有哪些模块没理（临时，做完归档，这行也删） | `docs/plans/MODULES_2026-12.md` |
| 跟 Baritone 逐个机制对过一遍，值得学的（临时，做完归档，这行也删） | `docs/plans/BARITONE_2026-12-30.md` |
