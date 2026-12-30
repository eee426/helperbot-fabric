# HelperBot（Fabric 服务端机器人模组）

每次会话自动加载，只放必须记住的几条和“去哪看”。规矩的全文、原因和例子在 `docs/DEV_GUIDELINES.md`，以那份为准；改规矩改那份，这里不展开。东西在哪、问哪个类，写在 `docs/ARCHITECTURE.md`。

## 每次都要守

1. **跟玩家说话一律用中文**，包括总结、汇报和最后一句。代码注释和提交说明用英文。
2. **动代码之前，两份都要看**：先读 `docs/DEV_GUIDELINES.md`（怎么做），再看 `docs/ARCHITECTURE.md` 的“每件事只问谁”（已经有的别自己另写）。
3. 查 bug：先量、先讲原因和打算怎么改，等玩家同意再动手。没量过的说“推测”。
4. 吃内存的测试（实测、加大堆内存）先问玩家。推送由玩家自己来。
5. 草稿、测试服、临时脚本都放项目里的 `work/`（不进 git），别放到电脑别处；测试世界跑完就删。

## 去哪看

| 想知道 | 看 |
|---|---|
| **现在按什么顺序做、做到哪了** | `docs/ROADMAP.md` |
| 每件事只问谁、整体怎么分层 | `docs/ARCHITECTURE.md` |
| 哪一层有哪些类、各管什么 | `docs/arch/` 里那一层的一份 |
| 还没修的 bug；修好的（只搜，不整份读） | `docs/BUGS.md`；`docs/BUGS_FIXED.md` |
| 场景怎么跑、怎么分组；每个的来历 | `docs/REGRESSION_TESTS.md`；`docs/tests/` |
| 待做的优化和新动作 | `docs/PERF_BACKLOG.md` |
| 为什么这样设计（初版） | `docs/DESIGN.md` |
| 试过没留的原型、调试工具、做完了的文档 | `docs/ARCHIVE.md`、`docs/archive/` |
| 真实世界实测怎么跑 | `docs/SOAK_FOR_AI.md` |
