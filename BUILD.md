# 本地开发说明

这是 RecursiveCraft **0.30.1** 的工程说明（Refined Storage 1.21.1 NeoForge 附属：源码 + 构建脚本）。
模组功能与命令用法见 [README.md](README.md)，这里只讲怎么在自己电脑上跑起来。

> Refined Storage 不需要手动下载：`build.gradle` 从 Modrinth Maven 拉取它，编译和运行（`runClient` / `runServer`）都用同一份。
> 仓库里也不带构建好的成品 jar，需要的话自己构建，或去 Releases 下载。

## 环境要求

| 项 | 要求 |
|---|---|
| JDK | **21**（必须，NeoForge 21.1 要求） |
| Gradle | 不需要单独装，仓库自带 wrapper（9.3.0） |
| 网络 | **仅首次构建**需要：下载 Gradle 发行包、NeoForge 21.1.229、Minecraft 1.21.1 资源、Refined Storage（Modrinth Maven），合计约 500 MB |
| 磁盘 | 建议预留 3 GB（Gradle 缓存 + 反编译产物 + 运行目录） |

## 目录结构

```
RecursiveCraft/
├── src/main/java/com/slvniubi1/recursivecraft/
│   ├── RecursiveCraft.java              模组入口、命令注册、无头自检
│   ├── plan/CraftPlanner.java           递归规划核心（多目标合并、需求收敛、燃料估算、重复/循环标记、强制配方）
│   ├── plan/CraftList.java              清单纯逻辑（增删改、24 项上限、累加合并）
│   ├── plan/CraftBatches.java           清单批次纯逻辑（命名/覆盖/上限）
│   ├── plan/CraftBatchStore.java        清单批次存档（player.dat）
│   ├── plan/CraftListStore.java         清单存档（玩家 persistentData）
│   ├── plan/RecipeStep.java             配方步骤模型（含配方 id 与候选描述）
│   ├── plan/RecipeOption.java           换配方 UI 的候选（id + 短描述）
│   ├── plan/RecipeChoiceStore.java     玩家存档里的手动配方选择（0.17）
│   ├── plan/RestockList.java           补料清单纯逻辑（合并/勾选/清理）
│   ├── plan/RestockStore.java          补料清单存档（player.dat）
│   ├── plan/MaterialGuide.java         缺口材料来源提示（注册名启发式）
│   ├── plan/RecipeComparison.java       配方对比：各方案连算一棵树并汇总
│   ├── stock/ExternalStock.java         外部库存抽象（含来源摘要）
│   ├── stock/MergedStock.java           多网络合并视图（0.13）
│   ├── stock/ExternalStockLoader.java   反射加载入口
│   ├── integration/                     RS 相关实现（类型隔离在这一层）
│   ├── autocraft/                       提交 / 预览 / 结果 / 任务快照模型
│   ├── network/TasksPayload.java        任务列表 S2C（0.18）
│   ├── network/TaskActionPayload.java   刷新 / 取消全部 C2S（0.18）
│   ├── network/PlansToListPayload.java  方案批量转清单 / 合并提交 C2S（0.19）
│   ├── network/BatchPreviewPayload.java 批量预演结果 S2C（0.20）
│   ├── network/RequestBatchPreviewPayload.java 批量预演请求 C2S（0.20）
│   ├── network/OrderAuditPayload.java      整单精算结果 S2C（0.21）
│   ├── network/RequestOrderAuditPayload.java 整单精算请求 C2S（0.21）
│   ├── network/RestockActionPayload.java 补料清单增删改 C2S（0.22）
│   ├── network/RestockListPayload.java  补料清单列表 S2C（0.22）
│   ├── network/PatternMatchPayload.java 配方 / 样板一致性结果 S2C（0.24）
│   ├── network/MaterialLocator.java     材料定位：树内引用/产出/注册名（0.27）
│   ├── network/CraftBatchActionPayload.java 批次保存/加载/删除 C2S（0.28）
│   ├── network/CraftBatchListPayload.java   批次列表 S2C（0.28）
│   ├── network/CraftBatchImportPayload.java 剪贴板 JSON 导入批次 C2S（0.29）
│   ├── plan/CraftBatchJson.java         批次库 JSON 编解码：只带注册名与数量（0.29）
│   ├── plan/BoundWorkstationStore.java  工作站绑定存档：最多 8 台 + 当前选中（0.29）
│   ├── network/WorkstationActionPayload.java 工作站绑定/切换/移除 C2S（0.29）
│   ├── network/WorkstationListPayload.java   工作站列表 S2C（0.29）
│   ├── network/RequestPatternMatchPayload.java 一致性检查请求 C2S（0.24）
│   ├── network/ProcessView.java         工序视图：拓扑排序 + 工作站分组 + 文本导出
│   ├── network/PatternAudit.java        样板体检：缺样板步骤、影响排序、样板建议
│   ├── network/PatternPlan.java         方案 JSON 编解码与校验（Gson 手写）
│   ├── network/PatternPlanStore.java    玩家存档里的方案库（player.dat）
│   ├── network/PatternPlan*Payload.java 方案保存/删除/列表的 C2S 与 S2C 包
│   ├── network/                         合成树/清单/提交/对比包、库存来源、工序视图、配方候选、回执、通道注册
│   ├── client/ProcessViewScreen.java    工序视图 Screen：分组/顺序、打勾、复制、筛选（仅客户端加载）
│   ├── client/PatternAuditScreen.java   样板体检 Screen：汇总、缺样板清单、树内定位（仅客户端加载）
│   ├── client/PatternPlanScreen.java    方案库 Screen：导入/导出/删除/多选转清单（仅客户端加载）
│   ├── client/PatternPlanDetailScreen.java 方案详情 Screen：逐条建议与复制（仅客户端加载）
│   ├── client/TasksScreen.java          任务面板 Screen：进度条、自动刷新、取消（0.18）
│   ├── client/BatchPreviewScreen.java   预演总览 Screen：逐目标结论、缺口、提交可行项（0.20）
│   ├── client/OrderAuditScreen.java     整单精算 Screen：合并缺口、库存对账、样板步骤（0.21）
│   ├── client/RestockListScreen.java    补料清单 Screen：勾选、进度、文本导出（0.22）
│   ├── client/PatternMatchScreen.java   一致性 Screen：逐项对比树配方与样板原料（0.24）
│   ├── client/HelpScreen.java           内置帮助与快捷键总览（0.25）
│   ├── client/MaterialLocatorScreen.java 材料定位 Screen：来源/引用/产出/复制 @id（0.27）
│   ├── client/CraftBatchScreen.java     批次库 Screen：保存/加载/删除 + JSON 导入导出（0.28 / 0.29）
│   ├── client/WorkstationScreen.java    工作站管理 Screen：绑定列表、切换、移除（0.29）
│   ├── client/RcScreen.java             界面基类：背景每帧只画一次，修默认模糊下发虚（0.30.1）
│   ├── client/RcMainSideButton.java     RS 网格统一入口侧边按钮（0.26）
│   ├── client/MainMenuScreen.java      统一入口菜单：树/清单/任务/工作站/帮助，1–5 数字键（0.26 / 0.29）
│   ├── client/TasksSideButton.java      RS 网格第三个侧按钮：时钟图标（0.18）
│   ├── client/                          合成树/清单/对比/工序/任务 Screen、搜索、换配方、聚合开关、下钻历史、三个 RS 网格侧按钮
│   └── command/CraftCommand.java        /rccraft 子命令
├── src/main/resources/META-INF/neoforge.mods.toml
├── .github/workflows/build.yml               CI：构建 + 带 RS 的服务端自检，打 v* tag 时发布 Release
├── run-server/                               无头自检运行目录（不在仓库里，首次需自己创建，见「无头自检」）
├── gradlew / gradlew.bat / gradle/           Gradle wrapper
├── dev-test.sh / dev-test.bat                一键构建 + 自检
├── build.gradle                              依赖 Refined Storage（Modrinth Maven，编译 + 运行）
├── LICENSE
└── README.md
```

## 构建

Linux / macOS / Windows 的 Git Bash：

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew build
# 产物：build/libs/RecursiveCraft-0.30.1.jar
```

Windows CMD / PowerShell：

```bat
set JAVA_HOME=C:\path\to\jdk-21
gradlew.bat build
```

> 第一次构建会下载 NeoForge、Minecraft 资源和 Refined Storage，正常需要几分钟到十几分钟，别中断。

## 无头自检（推荐）

```bash
./dev-test.sh          # Windows 用 dev-test.bat
```

`dev-test.sh` 会：校验 JDK 21 → `gradlew build` → 启动带 Refined Storage 的服务端跑自检 → 过滤出 `[RCC]` 日志。
验收口径和 CI 一致：日志里必须出现 `[RCC] selftest done`，且不能有 `MISMATCH`、`selftest failed` 或
`RS selftest skipped`，否则脚本以非零状态退出。

首次运行前需要 `run-server/eula.txt`。请先阅读 <https://aka.ms/MinecraftEULA>，同意的话写入 `eula=true`：

```bash
mkdir -p run-server && echo eula=true > run-server/eula.txt
```

`dev-test.sh` 找不到这个文件时会停下来提示，不会替你同意；`dev-test.bat` 会自动创建。

看到这类输出说明链路正常：

```
[RCC] RS selftest: inserted=64, read=64, snapshot=64, pickaxeNeeds=[oak_log x1]
[RCC] RS preview (main net, no pattern): NO_PATTERN
[RCC] RS autocraft submit: ... submit=SUBMITTED, tasks=1[READY:0%], cancelled=1
[RCC] RS pattern coverage: Oak Planks=true, Diamond Pickaxe=false
[RCC] tree payload roundtrip: OK entries=7 bases=4 stations=2 patterns=1/3 fuel=1 bytes=0
[RCC] process view selftest: OK steps=3 groups=2 crafts=9 numbered=true topo=true groupsOk=true text=true empty=true
[RCC] pattern audit selftest: OK total=3 ready=1 missing=2 unknown=0 partition=true detail=true allMissing=true unknownCase=true text=true roundtrip=true
[RCC] pattern plan selftest: OK suggestions=3 roundtrip=true inputs=true rejects=true list=true payload=true
[RCC] autocraft payload roundtrip: OK count=64 kind=SUCCESS bytes=0
[RCC] craft list selftest: OK crud=true capped=true merged=true(raw=15) payload=true empty=true action=true
[RCC] recipe switch selftest: OK options=2 switched=true fallback=true payload=true request=true
[RCC] recipe choice selftest: OK merge=true idempotent=true payload=true emptyStore=true
[RCC] tasks selftest: OK entries=2 actions=2
[RCC] plans to list selftest: OK merged=true overwrite=true payload=true
[RCC] batch preview selftest: OK summary=true payload=true
[RCC] order audit selftest: OK need=10 shortfall=5 split=true summary=true payload=true
[RCC] restock selftest: OK merge=true toggle=true reAdd=true clear=true payload=true emptyStore=true
[RCC] material guide selftest: OK raw=挖矿掉落的粗矿… ore=挖矿石… log=砍橡树… stick=…（推测）
[RCC] material locator selftest: OK uses=1 id=minecraft:iron_ingot produced=true query=@minecraft:iron_ingot absent=true
[RCC] craft batch selftest: OK name=true put=true cap=true remove=true payload=true emptyStore=true
[RCC] pattern match selftest: OK orderInsensitive=true detectsDiff=true payload=true
[RCC] recipe compare selftest: OK options=2 best=... units=4..6 listed=true sum=true diff=true bestIsMin=true pinned=true payload=true request=true
[RCC] RS stock aggregate selftest: OK networks=3 active=2 sources=2 inserted=32 added=32 merged=96 sum=96 label=RS 聚合 2 网络
```

可用环境变量（`dev-test.sh`）：

| 变量 | 作用 |
|---|---|
| `RCC_JAVA_HOME` | 指定 JDK 21 路径；不设置时使用 `JAVA_HOME` |
| `RCC_GRADLE_HOME` | 自定义 `GRADLE_USER_HOME` |
| `RCC_OFFLINE` | 非空时给 Gradle 加 `--offline`（依赖已经下载过、没有网络时用） |
| `RCC_TIMEOUT` | 服务端运行秒数，默认 180 |

## 客户端调试

```bash
./gradlew runClient
```

Refined Storage 由 Gradle 从 Modrinth Maven 解析并加入运行环境（`build.gradle` 里的 `runtimeOnly`），不需要手动把 jar 放进 `run/mods/`。

## 开发约定

1. **RS 是硬依赖**：`neoforge.mods.toml` 里为 `required`，不写「无 RS 降级」分支。
2. **类型隔离**：`net.refinedstorage.*` 只允许出现在 `integration` 包；跨包通过
   `AutocraftGateway` / `ExternalStockLoader` 的反射入口，避免类加载期炸掉。
3. **改版本号**要同步两处：`build.gradle` 的 `version` 与 `neoforge.mods.toml` 的 `version`（CI 会检查这两处一致）；
   改了网络包字段还要同步 `TreeNetworking` 的 `registrar("N")` 通道号。
4. 0.29 新增工作站绑定与批次 JSON 导入的网络包，通道升到 19（0.28 为 18；0.25 / 0.26 / 0.27 沿用通道 17）
5. 提交前至少跑一次 `./dev-test.sh`，确认各 `[RCC]` 自检阶段都通过（尤其 `craft list selftest`、`recipe switch selftest`、`recipe compare selftest`、`process view selftest`、`pattern audit selftest`、`pattern plan selftest`、`recipe choice selftest`、`tasks selftest`、`plans to list selftest`、`batch preview selftest`、`order audit selftest`、`restock selftest`、`material guide selftest`、`material locator selftest`、`craft batch selftest`、`pattern match selftest`、`RS stock aggregate selftest` 与 `RS pattern coverage`）。
   CI（`.github/workflows/build.yml`）在每次 push / PR 时会自动做同样的检查。

## 常见问题

| 现象 | 原因 / 处理 |
|---|---|
| `No matching toolchains found for Java 21` | `JAVA_HOME` 指向的不是 JDK 21，或 IDE 里用了旧 JDK |
| `Could not resolve maven.modrinth:...` | 访问不到 `https://api.modrinth.com/maven`，检查网络 / 代理；已下载过依赖时可用 `RCC_OFFLINE=1` |
| 首次 `gradlew` 卡在 `Downloading gradle-9.3.0-bin.zip` | 正常，网络慢可挂代理；也可本地装 Gradle 9.x 后直接用 `gradle` |
| `Failed to create mod ... NoClassDefFoundError` | RS 没有被加载进运行环境；先确认上一行的依赖能正常解析，再重跑 `dev-test.sh` |
| 服务端启动后没看到 `[RCC]` | 自检只在 `-Drecursivecraft.selftest=true` 时执行，`build.gradle` 的 `runServer` 已带上 |
| `dev-test.sh` 提示缺少 `eula.txt` | 阅读并同意 Mojang EULA 后创建 `run-server/eula.txt`，内容 `eula=true` |
| 中文输出乱码 | 源码统一 UTF-8，`build.gradle` 已设 `options.encoding = 'UTF-8'` |
