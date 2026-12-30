# 回归测试清单

> 记录机器人必须一直做对的场景。
>
> **自动化测试（2026-11-02 起）**：`scripts\run-scenarios.ps1` 在一个全新的超平坦世界里自动搭场景、
> 召唤机器人、加速运行，跑完把结果写进 `run\scenario-report.md`（失败的附最后 40 行日志）。
> 场景写在 `src/main/java/com/vale/helperbot/test/Scenarios.java`，编号和这份清单对应；编号前写着“手”的（手H1）是手动测的，跟自动场景里那个 H1 不是一回事。
> 只跑一部分：`scripts\run-scenarios.ps1 W2,H1`（按编号开头匹配）。
> 每次改完代码先跑一遍再交给人测；还没写成自动场景的条目，照旧手动测。
>
> **规则：游戏里发现新 bug 时，先把它写成这里的一个场景（能自动的写进 Scenarios.java），再去修。**
>
> 最后更新：2026-12-29（340 个自动场景）

每个场景检查两件事：**有没有做到**，以及**是不是用合理的方式做到的**（挖了几块、放了几块、掉了多少血、花了多久）。只看"到没到"抓不住"走法很蠢"这类 bug。

## 分组：编号开头是什么，就在哪份

同一种开头的都在一起；新加的场景写进对应的那份。

| 文件 | 管什么 | 编号开头 |
|---|---|---|
| `tests/MOVE.md` | 走路、挖、搭、落、绕路 | M、D、DG、DW、SD、IC、B、FH、H、ST、S、V、PP、LD、RE、LP |
| `tests/WATER.md` | 水下 | W、A、WB、AF、SW |
| `tests/KERNEL.md` | 寻路内核和身体，跟游戏对答案 | TE、RG、RC、MT、BB |
| `tests/FIGHT.md` | 打架、岩浆、吃东西 | FT、TH、X、LV、L、FD |
| `tests/TASKS.md` | 任务：采集、合成、打猎、去远处 | T、GP、DF、DR、TF、C、U、F、HU、E、SO、SI、RB、NE、I、GD、WH |
| `tests/RULES.md` | 安全与规则、保护区 | G、R、N、P、Z |

## 自动化测试是怎么搭的

已经做了（2026-11-02 起），没有用 Minecraft 自带的 GameTest 框架，是自己写的：设了环境变量 `HELPERBOT_SCENARIOS` 开服时，`test/ScenarioRunner` 在超平坦世界里一个接一个搭场景（`Arena`）、召唤机器人、加速运行、写报告、关服。用法见本文开头；`scripts\run-sweep.ps1` 是规划扫描。
