# Refined Storage 联动与实现要点

本页说明模组怎样读取 RS 库存、预演和提交自动合成，以及规划器里几个关键的实现选择。

## Refined Storage 联动

### 库存读取（0.2 引入，0.8 改为网格优先）

有两条路径，优先第一条：

**A. 玩家开着 RS 网格**（有线 / 无线 / 合成 / 便携）

```
player.containerMenu instanceof AbstractGridContainerMenu
  → menu.getRepository().copyBackingList().copyState()
  → ResourceAmount[] → 按 Item 合并
```

这是网格正在展示的那张网络，天然不受玩家与控制器距离影响；
用 `copyBackingList()` 而不是 `getViewList()`，避免被搜索框、资源类型过滤影响。

**B. 没开网格**：退回 0.2 的方块能力扫描。

```
RefinedStorageNeoForgeApi.INSTANCE.getNetworkNodeContainerProviderCapability()
  → level.getCapability(cap, pos, null)
  → NetworkNodeContainerProvider.getContainers()
  → container.getNode().getNetwork()
  → network.getComponent(StorageNetworkComponent.class)
  → storage.getAll()  // ResourceAmount 列表
```

| 项目 | 行为 |
|---|---|
| 优先级 | 打开的网格 → 附近网络 |
| 扫描范围（仅 B） | 以玩家为中心，水平 16 格、垂直 ±8 格 |
| 选择策略（仅 B） | 收集范围内所有网络，按「物品种类数 → 物品总数」排序取最大 |
| 聚合模式（0.13） | 网格网络 + 范围内其它非空网络，按 `Network` 对象去重，最多 8 张 |
| 统计粒度 | 按物品类型合并（忽略 NBT / 数据组件差异） |
| 快照时机 | 每次执行命令 / 打开树时取一次，计算过程中不再回读 |
| 兼容方式 | `ModList` 判断 + 反射加载桥接类，RS 缺席时零影响 |

聚合模式下识别「当前网格是哪张网络」的办法：有线网格的 `grid` 字段就是方块实体，
按坐标查能力即可；无线网格包着一层 `NetworkItemContext`，调用它的 `resolveNetwork()`。
便携网格是独立磁盘存储，不属于任何网络，识别不到也不会重复计数。
反射失败时最坏情况是把当前网络在扫描里多算一次——所以没有把这条路径当作默认，
玩家需要显式点「聚合」。

### 自动合成（0.4 引入，0.8 改为网格优先）

开网格时走 RS 自己的界面路径——与玩家在网格里点「开始」完全一致：

```
player.containerMenu instanceof PreviewProvider
  → getPreview(resource, amount, CancellationToken)   // 预演
  → startTask(resource, amount, PlayerActor, notify=false, TimeoutableCancellationToken)
  → Optional<TaskId> 非空 = 任务已入队
```

没开网格时退回：

```
network.getComponent(AutocraftingNetworkComponent.class)
  → getPatternsByOutput(ItemResource)   // 先查有没有样板
  → ensureTask(resource, amount, actor, CancellationToken.NONE)
  → EnsureResult: TASK_CREATED / TASK_ALREADY_RUNNING / MISSING_RESOURCES
```

两个实测踩到的坑，都已在代码里处理：

| 行为 | 处理 |
|---|---|
| `ensureTask` 的数量语义是「保证网络里最终有 N 个」，不是「再合成 N 个」 | 命令说明与提示按这个语义写 |
| 目标没有样板时，`ensureTask` **抛 `IllegalStateException`**，而不是返回 `MISSING_RESOURCES` | 调用前先 `getPatternsByOutput`，空则直接返回「没有样板」 |
| 样板计算中出现其它异常 | 捕获 `RuntimeException`，转成 `ERROR` 状态返回，不让命令崩 |

0.8 的网格路径还有两个差异：

| 行为 | 处理 |
|---|---|
| `PreviewProvider#startTask` 只返回 `Optional<TaskId>`，不告诉失败原因 | 生产路径**先预演**，只有 `SUCCESS` 才调用 `startTask`；返回空视为「预览后状态变化」，提示重试 |
| 菜单只暴露 `PreviewProvider`，拿不到样板数量 | 结果里的 `patternsForTarget/Total` 用 `-1` 表示未知，聊天输出自动省略这一段 |

### 提交前预演（0.5 新增）

`AutocraftingNetworkComponent` 同时实现了 `PreviewProvider`，可以直接问 RS：

```
component.getPreview(resource, amount, CancellationToken.NONE)   // 逐物品 available / missing / toCraft
component.getMaxAmount(resource, CancellationToken.NONE)         // 这个网络最多能做多少个
```

关键实现细节：

| 问题 | 做法 |
|---|---|
| 两个方法都返回 `CompletableFuture`，在 RS 自己的线程池执行 | 结果通过 `MinecraftServer.execute` **切回主线程**再发给玩家 |
| 「预览完成后再查上限」会在单线程执行器上自我等待 | 两个请求**并行发出**，用 `thenCombine` 合并 |
| RS 卡住或网络过大 | `orTimeout(10s)`，超时转成 `CANCELLED`，不阻塞服务端 |
| 玩家中途下线 / 服务端关闭 | 回调前检查 `hasDisconnected()`，`execute` 包 try-catch |
| `getMaxAmount` 失败 | `exceptionally(-1)` 降级，不影响主结论 |

`/rccraft auto` 与合成树面板的「提交」按钮共用同一条流程：**预演 → 只有 `SUCCESS` 才提交**，
避免提交后才知道做不了。面板里的提交结果显示在界面内，不刷聊天栏、也不关闭窗口。

预演输出示例：

```
┌─ 预演 · Diamond Pickaxe × 1
│  ✗ 缺 1 种材料
│   ◆ Ancient Debris  已有 4 / 缺 8
│  另需合成 2 种中间产物
│  网络最多可做 3 个
└─ 补齐条件后再预演
```

```
┌─ 预演 · Oak Planks × 4
│  ✓ 材料齐备，可以提交
│  计划合成 1 种中间产物
│  网络最多可做 4 个
└─ 运行 /rccraft auto 提交
```

`/rccraft tasks` 会列出进行中的任务：

```
● 自动合成任务：2 个
   · Diamond Pickaxe × 1  RUNNING 40%
   · Oak Planks × 8  EXTRACTING_INITIAL_RESOURCES 0%
```

## 实现要点

| 问题 | 做法 |
|---|---|
| 同种材料被多个槽位重复计算 | 全局需求表迭代展开到收敛，而不是逐层递归 |
| 解压配方造成死循环（钻石块 → 9 钻石） | 检测「原料是否由目标物品合成」并排除 |
| 复制配方自我膨胀（1 模板 + 7 钻石 → 2 模板） | 原料包含产物自身的配方一律排除 |
| 配方多选时挑到低效配方（1 竹子 = 1 木棍） | 按「每件产出所需原料槽位」算成本 |
| 矿石方块烧成品（钻石矿 → 钻石）被当成合成路径 | 矿石 → 非锭产物视为「精准采集备用路径」，不展开 |
| 循环配方（A 需要 B，B 需要 A） | 迭代轮次上限 + 已展开集合 |
| 清单里多个目标重复计算同一材料 | 先把所有目标的需求合并进同一张需求表，再统一展开 |
| 清单存在哪 | 玩家持久化数据（`player.dat`），不额外建文件，也不会随服务器重启丢失 |
| 附近有多套互不相连的 RS 网络 | 默认按存储规模取最丰富的一张；点「聚合」才合并，按 `Network` 对象去重 |
| 聚合时同一网络被扫到多次 | `findAll` 与合并层都按引用去重；当前网格的网络先识别再排除 |
| RS 未安装时类加载崩溃 | 桥接类反射加载，`NoClassDefFoundError` 静默降级 |

## 开发约定

**本项目所有功能都依赖 Refined Storage，不做「无 RS 降级」验证。**

- 测试环境固定保留 `run-server/mods/rs.jar`
- 任何验证都走 `./dev-test.sh`（构建 + 带 RS 跑服务端自检）
- 不再单独跑「不装 RS」场景

代码里仍保留反射隔离层（`AutocraftGateway` / `ExternalStockLoader`），
目的不是兼容缺席场景，而是避免类加载顺序问题——桥接类只在真正调用时才解析 RS 类型。
