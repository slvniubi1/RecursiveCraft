package com.slvniubi1.recursivecraft.plan;

import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 递归展开合成树。
 *
 * 算法：全局需求表迭代展开到收敛（而不是逐层递归），
 * 这样同一种中间材料会被合并，不会出现「4 块木板各要 1 个原木」的重复计算。
 *
 * <p>0.3 起支持工作台、熔炉/高炉/烟熏炉/营火、切石机、锻造台五类配方，
 * 统一抽象为 {@link RecipeStep}。</p>
 *
 * 完全独立实现，只使用 Minecraft 原生 RecipeManager。
 */
public final class CraftPlanner {

    /**
     * 节点类型。{@code REPEAT} 表示这种材料在别的分支已经展开过，
     * 这里只留一行引用，避免玩家误以为配方缺了原料。
     */
    public enum Kind { ROOT, CRAFT, BASE, STOCK, CYCLE, REPEAT }

    /**
     * 一行树节点。
     *
     * <p>{@code text} 是已经排版好的聊天输出；其余字段是结构化数据，
     * 供 GUI 直接渲染（物品图标、数量、工作站、操作次数）。</p>
     */
    public record Line(int depth, Kind kind, Component text,
                       ItemStack stack, long total, long stock,
                       String station, long crafts,
                       String recipeId, List<RecipeOption> recipeOptions,
                       int perCraft, List<ItemStack> ingredients,
                       RecipeStep.MachineTarget machineTarget) {

        /** 这条节点是否支持「换配方」：至少两条可选配方 */
        public boolean switchable() {
            return recipeOptions != null && recipeOptions.size() > 1;
        }
    }

    public static final class Plan {
        public final List<Line> lines = new ArrayList<>();
        /** 本次计划的根目标（0.10 起可以多个，清单模式就是多根） */
        public final List<ItemStack> roots = new ArrayList<>();
        /** 需要自行准备的基础材料（扣除库存后的净缺口） */
        public final Map<Item, Long> baseNeeded = new LinkedHashMap<>();
        /** 基础材料的总需求（不扣库存），0.21 精算用：covered = baseDemand - baseNeeded */
        public final Map<Item, Long> baseDemand = new LinkedHashMap<>();
        /** 本次计算使用的库存来源描述，例如「背包」「背包 + RS 网络」 */
        public String stockLabel = "背包";
        /** 参与计算的库存总物品种类 */
        public int stockKinds;
        /** 各工作站需要操作多少次 */
        public final Map<String, Long> stationUses = new LinkedHashMap<>();
        /** 工作站 -> 燃料估算，例如「燃料≈2 煤炭」；不烧燃料的工作站不出现 */
        public final Map<String, String> stationFuel = new LinkedHashMap<>();
        /** 计划里需要经过合成的物品种类（用于查 RS 样板覆盖） */
        public final Set<Item> craftItems = new java.util.LinkedHashSet<>();
        public String error;
        public boolean truncated;
    }

    /** 防止异常配方图导致单次规划无限扩张；正常树形规划通常远低于此上限。 */
    private static final int MAX_EXPANSIONS = 100_000;
    /** 单个物品最多展示多少条候选配方；超过后不显示换配方徽标，避免包体与界面失控 */
    private static final int MAX_RECIPE_OPTIONS = 64;
    /**
     * 行数上限。单目标通常 30–80 行，200 够用；0.10 的清单一次合并多个目标，
     * 需要更长的列表，客户端只绘制可见行，行数本身不会拖慢渲染。
     */
    private static final int MAX_LINES = 1200;
    private static final int MAX_COUNT = 99_999;

    /**
     * 非负数量统一使用饱和运算，避免超大清单或外部库存使 long 回绕成负数。
     */
    private static long saturatingAdd(long a, long b) {
        if (b > 0 && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        if (b < 0 && a < Long.MIN_VALUE - b) return Long.MIN_VALUE;
        return a + b;
    }

    private static long saturatingMultiply(long a, long b) {
        if (a <= 0 || b <= 0) return 0;
        if (a > Long.MAX_VALUE / b) return Long.MAX_VALUE;
        return a * b;
    }

    /** 参数均为正数；不使用 value + divisor - 1，避免加法溢出。 */
    private static long ceilDivPositive(long value, long divisor) {
        if (value <= 0 || divisor <= 0) return 0;
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }

    private static long remainingGap(long total, long availableStock, long alreadyProduced) {
        long covered = saturatingAdd(Math.max(0, availableStock), Math.max(0, alreadyProduced));
        return total > covered ? total - covered : 0;
    }

    /** 由无头服务器 CI 调用，覆盖最容易回绕的数量边界。 */
    public static boolean arithmeticSelfTest() {
        return saturatingAdd(Long.MAX_VALUE - 1, 2) == Long.MAX_VALUE
                && saturatingMultiply(Long.MAX_VALUE, 2) == Long.MAX_VALUE
                && ceilDivPositive(65, 64) == 2
                && ceilDivPositive(Long.MAX_VALUE, 64) == Long.MAX_VALUE / 64 + 1
                && remainingGap(10, Long.MAX_VALUE, 1) == 0
                && remainingGap(Long.MAX_VALUE, Long.MAX_VALUE - 4, 2) == 2;
    }

    /** 单次规划器的轻量诊断数据；仅用于定位热点，不参与配方选择。 */
    public record PlannerDiagnostics(long indexNanos, long planningNanos, int indexedRecipes,
                                      int machineRecipes, int expansions,
                                      int candidateEvaluations, int candidateCacheHits,
                                      int candidateCacheMisses, int inputCacheHits,
                                      int inputCacheMisses, int ingredientCacheHits,
                                      int ingredientCacheMisses, int chosenInputCacheHits,
                                      int chosenInputCacheMisses, int renderedLines) {}

    private long indexNanos;
    private long planningNanos;
    private int indexedRecipeCount;
    private int machineRecipeCount;
    private int expansionCount;
    private int candidateEvaluationCount;
    private int candidateCacheHitCount;
    private int candidateCacheMissCount;
    private int inputCacheHitCount;
    private int inputCacheMissCount;
    private int ingredientCacheHitCount;
    private int ingredientCacheMissCount;
    private int chosenInputCacheHitCount;
    private int chosenInputCacheMissCount;

    private final Level level;
    private final ServerPlayer player;
    private final HolderLookup.Provider registries;

    /** 输出物品 -> 候选配方（预建索引，跨配方类型） */
    private final Map<Item, List<RecipeStep>> byOutput = new HashMap<>();

    /** 已索引的 recipe id；选中机器优先，外部配方不能重复占用同一 id。 */
    private final Set<String> indexedRecipeIds = new HashSet<>();

    /** 配方产物 -> 所有配方输入物品，用于常数时间判断反向拆包关系。 */
    private final Map<Item, Set<Item>> inputsByOutput = new HashMap<>();

    /** 每条配方的槽位候选物品快照，避免规划期间反复分配 Ingredient.getItems() 数组。 */
    private final Map<RecipeStep, List<Item[]>> inputOptionsByStep = new IdentityHashMap<>();

    /** Ingredient 身份 -> 候选物品快照；索引与矿石输入筛选共用同一份解析结果。 */
    private final Map<Ingredient, Item[]> ingredientOptionsCache = new IdentityHashMap<>();

    /**
     * 配方转换结果跨规划请求复用。每次打开树都会新建 CraftPlanner，但配方本身在
     * 数据包重载前不会变化；缓存 RecipeHolder -> RecipeStep 可避免反复解析
     * 原版配方和 TACZ/Farmer's Delight 等外部适配器。
     *
     * <p>使用弱键，重载后旧 RecipeHolder 被回收即可释放缓存。</p>
     */
    private static final Map<RecipeHolder<?>, List<RecipeStep>> RECIPE_STEP_CACHE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Ingredient -> 候选物品数组，跨规划器复用；数组只读，不在规划中修改。 */
    private static final Map<Ingredient, Item[]> INGREDIENT_OPTIONS_CACHE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private record InputEvaluation(boolean covered, double score) {}

    /** RecipeStep 在本规划器生命周期内不可变；缓存反复比较所需的静态元数据。 */
    private record StepMetadata(double costPerItem, int stationPriority) {}

    /** 库存快照不变时，配方的覆盖状态与原料评分可跨多次规划复用。 */
    private final Map<RecipeStep, InputEvaluation> inputEvaluationCache = new IdentityHashMap<>();

    /** 避免每次选择配方都重新遍历 Ingredient 列表并解析工作站优先级。 */
    private final Map<RecipeStep, StepMetadata> stepMetadataCache = new IdentityHashMap<>();

    /** 候选槽位数组 -> 按当前固定库存选出的最佳原料；供评分与实际展开共用。 */
    private final Map<Item[], Item> chosenInputCache = new IdentityHashMap<>();

    /** 物品注册表路径对应的原料评分；同一物品在多条候选配方中只解析一次。 */
    private final Map<Item, Integer> materialScoreCache = new IdentityHashMap<>();

    /** 每种物品的总需求 */
    private final Map<Item, Long> demand = new LinkedHashMap<>();
    /** 每种物品计划通过合成产出的数量 */
    private final Map<Item, Long> produced = new HashMap<>();
    /** 每种物品实际选用的配方步骤 */
    private final Map<Item, RecipeStep> usedStep = new HashMap<>();
    /** 每种物品展开时选定的原料（顺序与配方 ingredient 一致） */
    private final Map<Item, List<Item>> expandInputs = new HashMap<>();

    /** 单线程规划中的循环检测复用工作区，避免每个新依赖节点都分配 DFS 容器。 */
    private final Set<Item> cycleCheckVisited = new HashSet<>();
    private final ArrayDeque<Item> cycleCheckPending = new ArrayDeque<>();
    /** 被选中配方链检测为循环的物品；渲染时明确标记而不是误报为基础材料。 */
    private final Set<Item> cyclicItems = new HashSet<>();

    /** 玩家手动指定的配方：物品 -> 配方 id（0.11） */
    private final Map<Item, String> forcedRecipes = new HashMap<>();
    /** 过滤掉解压配方后的候选列表，供 findStep 与换配方 UI 共用 */
    private final Map<Item, List<RecipeStep>> candidateCache = new HashMap<>();
    /** 配方候选的展示标签按物品缓存，避免每次渲染都重新构造 Component。 */
    private final Map<Item, List<RecipeOption>> recipeOptionCache = new HashMap<>();

    /** 当前这一次规划的产出；{@link #reset()} 会换一个新实例，配方索引与库存快照保留 */
    private Plan plan = new Plan();

    /** 当前正在渲染的根目标完整栈；只用于树图标，不参与需求计算。 */
    private ItemStack rootDisplay = ItemStack.EMPTY;

    /**
     * 本次请求的根目标。数量语义是「再合成 N 个」，因此展开根目标时
     * 不使用它在库存里的同种物品抵扣需求；其它材料仍正常扣库存。
     */
    private final Set<Item> rootItems = new HashSet<>();

    /** 规划开始时冻结的可用库存：背包 + 可选的外部库存（RS 网络） */
    private final Map<Item, Long> stock = new HashMap<>();

    public CraftPlanner(Level level, ServerPlayer player) {
        this(level, player, null);
    }

    public CraftPlanner(Level level, ServerPlayer player, Map<Item, Long> externalStock) {
        this(level, player, externalStock, false);
    }

    /**
     * @param ignoreStock true 时不读背包与外部库存。
     *                    配方对比要比较「配方本身的总消耗」，库存会把两边的缺口
     *                    都抹平成 0，看不出差别，所以对比专用实例走这个分支。
     */
    public CraftPlanner(Level level, ServerPlayer player, Map<Item, Long> externalStock,
                        boolean ignoreStock) {
        this.level = level;
        this.player = player;
        this.registries = level.registryAccess();
        if (!ignoreStock) {
            this.stock.putAll(snapshotInventory(player));
            if (externalStock != null && !externalStock.isEmpty()) {
                externalStock.forEach((item, amount) -> {
                    if (amount > 0) stock.merge(item, amount, CraftPlanner::saturatingAdd);
                });
                plan.stockLabel = "背包 + 外部存储";
            }
        }
        plan.stockKinds = stock.size();
        long indexStarted = System.nanoTime();
        indexSelectedMachineRecipes();
        indexRecipes();
        indexRecipeInputs();
        this.indexNanos = Math.max(0L, System.nanoTime() - indexStarted);
        this.indexedRecipeCount = byOutput.values().stream().mapToInt(List::size).sum();
    }

    /** 返回本实例的索引与最近一次规划统计；不会改变规划状态。 */
    public PlannerDiagnostics diagnostics() {
        return new PlannerDiagnostics(indexNanos, planningNanos, indexedRecipeCount, machineRecipeCount,
                expansionCount, candidateEvaluationCount, candidateCacheHitCount,
                candidateCacheMissCount, inputCacheHitCount, inputCacheMissCount,
                ingredientCacheHitCount, ingredientCacheMissCount,
                chosenInputCacheHitCount, chosenInputCacheMissCount, plan.lines.size());
    }

    /** 仅计算背包内容，供命令与外部库存合并 */
    public static Map<Item, Long> snapshotInventory(ServerPlayer player) {
        Map<Item, Long> bag = new HashMap<>();
        if (player == null) return bag;
        var inv = player.getInventory();
        for (ItemStack s : inv.items) {
            if (!s.isEmpty()) bag.merge(s.getItem(), (long) s.getCount(), CraftPlanner::saturatingAdd);
        }
        for (ItemStack s : inv.offhand) {
            if (!s.isEmpty()) bag.merge(s.getItem(), (long) s.getCount(), CraftPlanner::saturatingAdd);
        }
        return bag;
    }

    public void setStockLabel(String label) {
        this.plan.stockLabel = label;
    }

    /** 当前这次规划的库存来源描述 */
    public String stockLabel() {
        return plan.stockLabel;
    }

    /**
     * 指定某种物品必须用哪条配方（0.11 手动换配方）。
     *
     * <p>按配方 id 而不是下标：配方重载后下标可能指向别的配方，id 不会。
     * 指定的 id 不在候选里时静默回退到自动选择，保证坏数据不会让整棵树算不出来。</p>
     */
    public CraftPlanner forceRecipe(Item item, String recipeId) {
        if (item != null && recipeId != null && !recipeId.isBlank()) {
            forcedRecipes.put(item, recipeId);
        }
        return this;
    }

    public CraftPlanner forceRecipes(Map<Item, String> choices) {
        if (choices != null) {
            choices.forEach(this::forceRecipe);
        }
        return this;
    }

    /**
     * 清空这一次规划的所有状态，保留配方索引与库存快照。
     *
     * <p>配方对比要用同一个实例连续算好几套方案：配方索引是全量配方扫描出来的，
     * 每套方案都重建一次会把界面卡住。手动指定的配方也会清掉——对比时每个方案
     * 各自指定根配方，不该继承上一条的选择。</p>
     */
    public CraftPlanner reset() {
        demand.clear();
        produced.clear();
        expansionCount = 0;
        candidateEvaluationCount = 0;
        candidateCacheHitCount = 0;
        candidateCacheMissCount = 0;
        inputCacheHitCount = 0;
        inputCacheMissCount = 0;
        ingredientCacheHitCount = 0;
        ingredientCacheMissCount = 0;
        chosenInputCacheHitCount = 0;
        chosenInputCacheMissCount = 0;
        usedStep.clear();
        expandInputs.clear();
        cyclicItems.clear();
        // reset() 也负责复位可复用的 DFS 工作区，确保同一规划器实例
        // 在配方对比等连续多轮规划场景下完全隔离。
        cycleCheckVisited.clear();
        cycleCheckPending.clear();
        forcedRecipes.clear();
        rootItems.clear();
        String label = plan.stockLabel;
        int kinds = plan.stockKinds;
        plan = new Plan();
        plan.stockLabel = label;
        plan.stockKinds = kinds;
        return this;
    }

    /** 某个物品的全部可用候选配方（已排除解压/回收），顺序与界面「配方 i/N」一致。 */
    public List<RecipeStep> candidates(Item item) {
        return candidatesFor(item);
    }

    public Plan run(ItemStack target, long count) {
        if (target == null || target.isEmpty()) return run(List.of());
        return run(List.of(withCount(target, count)));
    }

    /**
     * 多目标规划（0.10 清单模式）。
     *
     * <p>所有目标的需求先合并进同一张需求表再统一展开，所以「两个目标都要木板」
     * 只会按总量算一次，不会各算一遍；最后按目标逐棵渲染，材料总量与缺口
     * 是合并后的真实值。</p>
     */
    public Plan run(List<ItemStack> targets) {
        long started = System.nanoTime();
        try {
            return runInternal(targets);
        } finally {
            planningNanos = Math.max(0L, System.nanoTime() - started);
        }
    }

    private Plan runInternal(List<ItemStack> targets) {
        if (targets == null || targets.isEmpty()) return reset().plan;
        rootItems.clear();
        for (ItemStack target : targets) {
            if (target == null || target.isEmpty()) continue;
            Item item = target.getItem();
            long amount = Math.max(1, Math.min(MAX_COUNT, target.getCount()));
            demand.merge(item, amount, CraftPlanner::saturatingAdd);
            rootItems.add(item);
            plan.roots.add(withCount(target, amount));
        }
        // 输入列表可能只包含 null / 空物品；不能把上一次规划结果当成本次结果返回。
        if (plan.roots.isEmpty()) return reset().plan;

        // 只把需求发生变化的物品加入队列。旧实现每轮复制并扫描整个 demand，
        // 配方树越大、层数越深，越容易重复检查已经收敛的节点。
        ArrayDeque<Item> pending = new ArrayDeque<>();
        Set<Item> queued = new HashSet<>();
        Set<Item> unavailable = new HashSet<>();
        for (ItemStack root : plan.roots) {
            Item item = root.getItem();
            if (queued.add(item)) pending.addLast(item);
        }

        int expansions = 0;
        while (!pending.isEmpty()) {
            if (expansions++ >= MAX_EXPANSIONS) {
                plan.error = "配方依赖节点过多，已达到本次规划安全上限";
                break;
            }
            expansionCount++;
            Item item = pending.removeFirst();
            queued.remove(item);

            long total = demand.getOrDefault(item, 0L);
            long available = availableFor(item);
            long already = produced.getOrDefault(item, 0L);
            long gap = remainingGap(total, available, already);
            if (gap <= 0 || cyclicItems.contains(item) || unavailable.contains(item)) continue;

            // 配方选择只依赖候选、库存与手动指定，不依赖本轮需求量。
            // 一个物品第一次展开后复用已选步骤和输入，避免重复评分与拆解 Ingredient。
            RecipeStep step = usedStep.get(item);
            boolean firstExpansion = step == null;
            if (firstExpansion) step = findStep(item);
            if (step == null) {
                unavailable.add(item);
                continue;
            }
            plan.craftItems.add(item);

            int per = step.perCraft();
            long crafts = ceilDivPositive(gap, per);

            List<Item> inputs;
            if (firstExpansion) {
                inputs = new ArrayList<>();
                for (Item[] options : inputOptionsByStep.getOrDefault(step, List.of())) {
                    if (options.length == 0) continue;
                    Item input = chooseOption(options);
                    if (input != null) inputs.add(input);
                }

                // 在首次增加需求之前检查依赖路径，阻止新边闭合成环。
                boolean cycle = inputs.contains(item)
                        || hasDependencyPath(inputs, item, expandInputs);
                if (cycle) {
                    cyclicItems.add(item);
                    plan.error = "检测到循环配方，已停止相关分支展开";
                    continue;
                }
                usedStep.put(item, step);
                expandInputs.put(item, inputs);
            } else {
                inputs = expandInputs.getOrDefault(item, List.of());
            }

            produced.merge(item, saturatingMultiply(crafts, per), CraftPlanner::saturatingAdd);
            for (Item input : inputs) {
                long before = demand.getOrDefault(input, 0L);
                long after = saturatingAdd(before, crafts);
                if (after == before) continue;
                demand.put(input, after);
                if (queued.add(input)) pending.addLast(input);
            }
        }

        // rendered 跨根共享：第二个目标里已经展开过的材料只留一行引用
        Set<Item> rendered = new HashSet<>();
        for (ItemStack root : plan.roots) {
            rootDisplay = root.copy();
            render(root.getItem(), 0, new HashSet<>(), rendered);
        }
        rootDisplay = ItemStack.EMPTY;
        summarize();
        return plan;
    }

    /**
     * 从一组新输入同时检查是否能到达 target。
     * 多输入槽位共享一次 DFS 和 visited 集合，避免逐槽位重复遍历同一段依赖图。
     */
    private boolean hasDependencyPath(List<Item> starts, Item target,
                                      Map<Item, List<Item>> graph) {
        // 初始依赖图为空是常见情况；无需启动 DFS。
        if (starts.isEmpty() || graph.isEmpty()) return false;

        // 规划器只在当前线程执行一次规划；复用工作区可减少大型配方树中的短命对象。
        Set<Item> visited = cycleCheckVisited;
        ArrayDeque<Item> pending = cycleCheckPending;
        // 工作区属于规划器实例；无论 DFS 正常结束、提前命中还是抛出异常，
        // 都必须清空，避免下一次规划继承上一次的访问状态。
        visited.clear();
        pending.clear();
        try {
            pending.addAll(starts);
            while (!pending.isEmpty()) {
                Item current = pending.removeLast();
                if (current == target) return true;
                if (!visited.add(current)) continue;
                for (Item dependency : graph.getOrDefault(current, List.of())) {
                    if (!visited.contains(dependency)) pending.addLast(dependency);
                }
            }
            return false;
        } finally {
            pending.clear();
            visited.clear();
        }
    }

    /** CI 启动自检：验证长度为三的依赖环也能被识别。 */
    public static boolean cycleDetectionSelfTest() {
        Item a = net.minecraft.world.item.Items.STICK;
        Item b = net.minecraft.world.item.Items.PAPER;
        Item d = net.minecraft.world.item.Items.BOOK;
        Map<Item, List<Item>> graph = new HashMap<>();
        graph.put(a, List.of(b));
        graph.put(b, List.of(d));
        graph.put(d, List.of(a));
        // 静态自检使用独立工作区，避免依赖某个游戏世界中的规划器实例。
        return hasDependencyPathForTest(List.of(d), a, graph)
                && hasDependencyPathForTest(List.of(a), d, graph)
                && !hasDependencyPathForTest(List.of(a), d, Map.of(a, List.of(b)));
    }

    private static boolean hasDependencyPathForTest(List<Item> starts, Item target,
                                                     Map<Item, List<Item>> graph) {
        Set<Item> visited = new HashSet<>();
        ArrayDeque<Item> pending = new ArrayDeque<>(starts);
        while (!pending.isEmpty()) {
            Item current = pending.removeLast();
            if (current == target) return true;
            if (!visited.add(current)) continue;
            for (Item dependency : graph.getOrDefault(current, List.of())) {
                if (!visited.contains(dependency)) pending.addLast(dependency);
            }
        }
        return false;
    }

    private static ItemStack withCount(ItemStack stack, long count) {
        ItemStack copy = stack.copy();
        copy.setCount((int) Math.max(1, Math.min(MAX_COUNT, count)));
        return copy;
    }

    // ------------------------------------------------------------------
    // 配方索引与选择
    // ------------------------------------------------------------------

    private void indexRecipes() {
        for (RecipeHolder<?> holder : level.getRecipeManager().getRecipes()) {
            for (RecipeStep step : cachedSteps(holder)) {
                addIndexedStep(step);
            }
        }
    }

    /** 同一条配方只转换一次；结果列表不可变，可安全在多个规划器间共享。 */
    private List<RecipeStep> cachedSteps(RecipeHolder<?> holder) {
        List<RecipeStep> cached = RECIPE_STEP_CACHE.get(holder);
        if (cached != null) return cached;
        List<RecipeStep> built = new ArrayList<>(2);
        RecipeStep vanilla = toStep(holder);
        if (vanilla != null) {
            built.add(vanilla);
        } else {
            built.addAll(ExternalRecipeRegistry.adaptAll(holder, registries));
        }
        List<RecipeStep> result = built.isEmpty() ? List.of() : List.copyOf(built);
        RECIPE_STEP_CACHE.put(holder, result);
        return result;
    }

    private void addIndexedStep(RecipeStep step) {
        if (!ExternalRecipeRegistry.isValid(step)) return;
        if (!indexedRecipeIds.add(step.id())) return;
        byOutput.computeIfAbsent(step.result().getItem(), k -> new ArrayList<>()).add(step);
        indexedRecipeCount++;
    }

    /**
     * 将当前选中的绑定机器配方纳入递归候选。
     *
     * <p>仅读取已加载且仍与绑定方块匹配的机器；不会加载区块，也不会操作机器。
     * 暂时只索引选中的一台机器，避免把不同机器的输入库存错误地视为共享库存。</p>
     */
    private void indexSelectedMachineRecipes() {
        if (player == null) return;
        BoundMachineStore.Machine machine = BoundMachineStore.selected(player);
        if (machine == null || !(level instanceof ServerLevel serverLevel)
                || !serverLevel.dimension().location().equals(machine.dimension())
                || !serverLevel.hasChunkAt(machine.pos())) return;

        var actualId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(serverLevel.getBlockState(machine.pos()).getBlock());
        if (!machine.blockId().equals(actualId)) return;
        var blockEntity = serverLevel.getBlockEntity(machine.pos());
        if (blockEntity == null) return;

        MachineRecipeAdapterRegistry.MachineSnapshot snapshot;
        try {
            snapshot = MachineRecipeAdapterRegistry.inspect(player, serverLevel, machine.pos(),
                    machine.blockId(), blockEntity);
        } catch (Throwable error) {
            System.err.println("[RCC] machine recipe adapter failed during planning for "
                    + machine.blockId() + ": " + error);
            return;
        }
        if (snapshot == null) return;

        for (MachineRecipeAdapterRegistry.Recipe recipe : snapshot.availableRecipes()) {
            if (recipe == null || recipe.results().isEmpty()) continue;
            for (ItemStack result : recipe.results()) {
                if (result == null || result.isEmpty()) continue;
                List<Ingredient> inputs = new ArrayList<>();
                for (MachineRecipeAdapterRegistry.Ingredient input : recipe.ingredients()) {
                    if (input == null || input.alternatives().isEmpty()) continue;
                    ItemStack[] alternatives = input.alternatives().stream()
                            .filter(stack -> stack != null && !stack.isEmpty())
                            .map(ItemStack::copy).toArray(ItemStack[]::new);
                    if (alternatives.length == 0) continue;
                    Ingredient ingredient = Ingredient.of(alternatives);
                    for (int n = 0; n < input.count(); n++) inputs.add(ingredient);
                }
                if (inputs.isEmpty()) continue;
                // 执行桥接按 RecipeStep.id 与机器适配器请求中的真实配方 ID 做严格匹配。
                // 机器身份已经单独保存在 MachineTarget 中，不要把机器名称拼进配方 ID。
                String recipeId = recipe.id().toString();
                RecipeStep.MachineTarget target = new RecipeStep.MachineTarget(
                        machine.name(), machine.dimension(), machine.pos(), machine.blockId());
                RecipeStep step = new RecipeStep(recipeId, result.copy(), List.copyOf(inputs),
                        "机器 · " + machine.name(), target);
                if (!indexedRecipeIds.add(step.id())) continue;
                byOutput.computeIfAbsent(result.getItem(), key -> new ArrayList<>()).add(step);
                machineRecipeCount++;
            }
        }
    }

    /**
     * 一次性建立「产物 -> 可能消耗的输入物品」反向索引。
     * 原先过滤拆包配方时，会对每个候选输入再次扫描该输入的全部配方及槽位，
     * 候选多、模组配方复杂时容易形成多层嵌套扫描。
     */
    private void indexRecipeInputs() {
        for (Map.Entry<Item, List<RecipeStep>> entry : byOutput.entrySet()) {
            Set<Item> inputs = new HashSet<>();
            for (RecipeStep step : entry.getValue()) {
                List<Item[]> slots = new ArrayList<>(step.inputs().size());
                for (Ingredient ingredient : step.inputs()) {
                    if (ingredient.isEmpty()) {
                        slots.add(new Item[0]);
                        continue;
                    }
                    Item[] alternatives = ingredientOptions(ingredient);
                    slots.add(alternatives);
                    inputs.addAll(Arrays.asList(alternatives));
                }
                inputOptionsByStep.put(step, List.copyOf(slots));
            }
            if (!inputs.isEmpty()) {
                inputsByOutput.put(entry.getKey(), inputs);
            }
        }
    }

    /** 把原版配方转成统一模型；不支持的配方类型返回 null */
    private RecipeStep toStep(RecipeHolder<?> holder) {
        Recipe<?> recipe = holder.value();
        String id = holder.id().toString();
        if (recipe instanceof CraftingRecipe crafting) {
            if (crafting.isSpecial()) return null;
            ItemStack out = crafting.getResultItem(registries);
            if (out.isEmpty()) return null;
            List<Ingredient> inputs = new ArrayList<>(crafting.getIngredients());
            if (inputs.stream().allMatch(Ingredient::isEmpty)) return null;
            return new RecipeStep(id, out, inputs, "工作台");
        }
        if (recipe instanceof AbstractCookingRecipe cooking) {
            ItemStack out = cooking.getResultItem(registries);
            if (out.isEmpty()) return null;
            List<Ingredient> inputs = new ArrayList<>(cooking.getIngredients());
            if (inputs.isEmpty()) return null;
            // 矿石方块烧出的非锭产物（钻石、煤、红石、青金石、绿宝石、石英…）：
            // 主获取方式是直接挖掘掉落，烧矿只是精准采集的备用路径，不算合成途径
            if (isOreInput(inputs.get(0)) && !isIngotLike(out.getItem())) return null;
            return new RecipeStep(id, out, inputs, stationOf(cooking.getType()));
        }
        if (recipe instanceof StonecutterRecipe stonecutting) {
            ItemStack out = stonecutting.getResultItem(registries);
            if (out.isEmpty()) return null;
            List<Ingredient> inputs = new ArrayList<>(stonecutting.getIngredients());
            if (inputs.isEmpty()) return null;
            return new RecipeStep(id, out, inputs, "切石机");
        }
        if (recipe instanceof SmithingTransformRecipe smithing) {
            ItemStack out = smithing.getResultItem(registries);
            if (out.isEmpty()) return null;
            // 锻造配方没有重写 getIngredients()，三个原料是包私有字段，只能反射读
            List<Ingredient> inputs = new ArrayList<>(3);
            inputs.add(readIngredient(smithing, "template"));
            inputs.add(readIngredient(smithing, "base"));
            inputs.add(readIngredient(smithing, "addition"));
            if (inputs.stream().allMatch(Ingredient::isEmpty)) return null;
            return new RecipeStep(id, out, inputs, "锻造台");
        }
        return null;
    }

    private static String stationOf(RecipeType<?> type) {
        if (type == RecipeType.SMELTING) return "熔炉";
        if (type == RecipeType.BLASTING) return "高炉";
        if (type == RecipeType.SMOKING) return "烟熏炉";
        if (type == RecipeType.CAMPFIRE_COOKING) return "营火";
        return "加热";
    }

    private static Ingredient readIngredient(SmithingTransformRecipe recipe, String field) {
        try {
            Field f = SmithingTransformRecipe.class.getDeclaredField(field);
            f.setAccessible(true);
            Object value = f.get(recipe);
            return value instanceof Ingredient ingredient ? ingredient : Ingredient.EMPTY;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return Ingredient.EMPTY;
        }
    }

    /** 原料里是否包含矿石方块 */
    private boolean isOreInput(Ingredient ingredient) {
        for (Item option : ingredientOptions(ingredient)) {
            var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(option);
            if (key != null && key.getPath().endsWith("_ore")) return true;
        }
        return false;
    }

    /** 同一个 Ingredient 在整个规划器生命周期内只展开一次候选物品。 */
    private Item[] ingredientOptions(Ingredient ingredient) {
        Item[] cached = ingredientOptionsCache.get(ingredient);
        if (cached != null) {
            ingredientCacheHitCount++;
            return cached;
        }
        cached = INGREDIENT_OPTIONS_CACHE.get(ingredient);
        if (cached != null) {
            ingredientOptionsCache.put(ingredient, cached);
            ingredientCacheHitCount++;
            return cached;
        }
        ingredientCacheMissCount++;
        ItemStack[] stacks = ingredient.getItems();
        Item[] options = new Item[stacks.length];
        int count = 0;
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty()) options[count++] = stack.getItem();
        }
        if (count != options.length) options = Arrays.copyOf(options, count);
        ingredientOptionsCache.put(ingredient, options);
        INGREDIENT_OPTIONS_CACHE.put(ingredient, options);
        return options;
    }

    /** 锭 / 粒这类必须烧炼才能得到的产物 */
    private static boolean isIngotLike(Item item) {
        var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
        String path = key == null ? "" : key.getPath();
        return path.endsWith("_ingot") || path.endsWith("_nugget");
    }

    /**
     * 选取一条配方，规则依次是：
     *
     * <ol>
     *   <li>排除解压 / 回收配方（原料本身能由目标合成）；</li>
     *   <li>优先选原料在库存里拿得到的；</li>
     *   <li>再选每件成本更低的；</li>
     *   <li>平手时按工作站优先级：工作台 &gt; 切石机 &gt; 熔炉 &gt; 高炉 &gt; 烟熏炉 &gt; 营火 &gt; 锻造台。</li>
     * </ol>
     */
    private RecipeStep findStep(Item item) {
        List<RecipeStep> candidates = candidatesFor(item);
        if (candidates.isEmpty()) return null;

        // 玩家指定过配方：只要 id 还在候选里就用它，否则回退到自动选择
        String forced = forcedRecipes.get(item);
        if (forced != null) {
            for (RecipeStep step : candidates) {
                if (step.id().equals(forced)) return step;
            }
        }

        RecipeStep best = null;
        boolean bestCovered = false;
        double bestCost = Double.MAX_VALUE;
        int bestPriority = Integer.MAX_VALUE;
        double bestInput = Double.MAX_VALUE;

        for (RecipeStep step : candidates) {
            candidateEvaluationCount++;
            InputEvaluation evaluation = inputEvaluationCache.get(step);
            if (evaluation == null) {
                inputCacheMissCount++;
                evaluation = evaluateInputs(step);
                inputEvaluationCache.put(step, evaluation);
            } else {
                inputCacheHitCount++;
            }
            boolean covered = evaluation.covered();
            StepMetadata metadata = stepMetadataCache.computeIfAbsent(step,
                    key -> new StepMetadata(key.costPerItem(), stationPriority(key.station())));
            double cost = metadata.costPerItem();
            int priority = metadata.stationPriority();
            double inputs = evaluation.score();

            boolean better;
            if (best == null) {
                better = true;
            } else if (covered != bestCovered) {
                better = covered;
            } else if (Math.abs(cost - bestCost) > 1.0E-6) {
                better = cost < bestCost;
            } else if (priority != bestPriority) {
                better = priority < bestPriority;
            } else {
                better = inputs < bestInput - 1.0E-9;
            }

            if (better) {
                best = step;
                bestCovered = covered;
                bestCost = cost;
                bestPriority = priority;
                bestInput = inputs;
            }
        }
        return best;
    }

    /**
     * 可选配方列表：排除解压 / 回收配方，其余按配方注册顺序。
     *
     * <p>顺序就是发给玩家的「配方 1/N」顺序，候选缓存保证同一次规划里
     * 下标与内容一致。</p>
     */
    private List<RecipeStep> candidatesFor(Item item) {
        List<RecipeStep> cached = candidateCache.get(item);
        if (cached != null) {
            candidateCacheHitCount++;
            return cached;
        }
        candidateCacheMissCount++;
        List<RecipeStep> all = byOutput.get(item);
        if (all == null || all.isEmpty()) {
            candidateCache.put(item, List.of());
            return List.of();
        }
        List<RecipeStep> usable = new ArrayList<>(all.size());
        for (RecipeStep step : all) {
            if (!isDecompression(item, step)) usable.add(step);
        }
        List<RecipeStep> result = usable.isEmpty() ? List.of() : List.copyOf(usable);
        candidateCache.put(item, result);
        return result;
    }

    /** 给当前选中的配方生成 UI 描述；只有一条候选时返回空列表，不占界面空间。 */
    private List<RecipeOption> optionsFor(Item item, RecipeStep chosen) {
        return recipeOptionCache.computeIfAbsent(item, key -> {
            List<RecipeStep> candidates = candidatesFor(key);
            if (candidates.size() < 2 || candidates.size() > MAX_RECIPE_OPTIONS) return List.of();
            List<RecipeOption> options = new ArrayList<>(candidates.size());
            for (RecipeStep step : candidates) {
                options.add(new RecipeOption(step.id(), step.label()));
            }
            return List.copyOf(options);
        });
    }


    private static int stationPriority(String station) {
        return switch (station) {
            case "工作台" -> 0;
            case "切石机" -> 1;
            case "熔炉" -> 2;
            case "高炉" -> 3;
            case "烟熏炉" -> 4;
            case "营火" -> 5;
            case "锻造台" -> 6;
            default -> 9;
        };
    }

    private boolean isDecompression(Item target, RecipeStep step) {
        List<Item[]> inputs = inputOptionsByStep.getOrDefault(step, List.of());
        int slots = 0;
        for (Item[] options : inputs) {
            if (options.length > 0) slots++;
        }
        boolean canDecompress = step.perCraft() > slots;
        for (Item[] options : inputs) {
            for (Item source : options) {
                // 输入就是产物本身：复制 / 拆包配方（例如模板复制：1 模板 + 7 钻石 → 2 模板），
                // 拿它当获取途径会变成「有模板才能造模板」的循环论证
                if (source == target) return true;
                // 普通压缩配方无需查询反向索引；只有产出多于输入槽位时才可能是拆包。
                if (canDecompress) {
                    Set<Item> sourceInputs = inputsByOutput.get(source);
                    if (sourceInputs != null && sourceInputs.contains(target)) {
                        // 只有「拆包」方向才过滤；压缩方向（9 铁锭 → 1 铁块）仍然保留。
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 单次遍历同时计算库存覆盖与原料难度评分，避免候选配方的槽位被扫描两遍。
     * 每个槽位仍按库存最多的候选材料计分，平手时保持原有首次出现优先。
     */
    private InputEvaluation evaluateInputs(RecipeStep step) {
        boolean covered = true;
        double score = 0;
        for (Item[] options : inputOptionsByStep.getOrDefault(step, List.of())) {
            if (options.length == 0) continue;
            Item best = chooseOption(options);
            if (best == null || countStock(best) <= 0) covered = false;
            if (best != null) score += materialScore(best);
        }
        return new InputEvaluation(covered, score);
    }

    private int materialScore(Item item) {
        return materialScoreCache.computeIfAbsent(item, CraftPlanner::calculateMaterialScore);
    }

    private static int calculateMaterialScore(Item item) {
        var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
        String path = key == null ? "" : key.getPath();
        if (path.startsWith("raw_")) return 0;
        if (path.startsWith("deepslate_")) return 3;
        if (path.endsWith("_ore")) return 2;
        return 1;
    }

    /** 在多个候选材料里挑一个：优先库存多的，其次保持首次出现的顺序 */
    private Item chooseOption(Item[] options) {
        Item cached = chosenInputCache.get(options);
        if (cached != null) {
            chosenInputCacheHitCount++;
            return cached;
        }
        chosenInputCacheMissCount++;

        Item best = null;
        long bestStock = Long.MIN_VALUE;
        for (Item candidate : options) {
            if (candidate == null) continue;
            long available = countStock(candidate);
            if (best == null || available > bestStock) {
                best = candidate;
                bestStock = available;
            }
        }
        if (best != null) chosenInputCache.put(options, best);
        return best;
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    private static boolean isLastInputOccurrence(List<Item> inputs, int index) {
        Item item = inputs.get(index);
        for (int i = index + 1; i < inputs.size(); i++) {
            if (inputs.get(i) == item) return false;
        }
        return true;
    }

    private record RenderTask(Item item, int depth, boolean exit) {}

    private static void pushInputsForRender(ArrayDeque<RenderTask> pending,
                                            List<Item> inputs, int depth) {
        if (inputs.size() <= 8) {
            for (int i = inputs.size() - 1; i >= 0; i--) {
                if (isLastInputOccurrence(inputs, i)) {
                    pending.push(new RenderTask(inputs.get(i), depth, false));
                }
            }
        } else {
            // 大型模组配方保留 HashSet 路径，避免二次扫描造成 O(n²)。
            Set<Item> seenInputs = new HashSet<>();
            for (int i = inputs.size() - 1; i >= 0; i--) {
                Item input = inputs.get(i);
                if (seenInputs.add(input)) {
                    pending.push(new RenderTask(input, depth, false));
                }
            }
        }
    }

    /** 无头 CI：验证小型与大型输入列表均去重且保持 DFS 展示顺序。 */
    public static boolean renderInputDedupSelfTest() {
        List<Item> small = List.of(
                net.minecraft.world.item.Items.STICK,
                net.minecraft.world.item.Items.PAPER,
                net.minecraft.world.item.Items.STICK,
                net.minecraft.world.item.Items.BOOK,
                net.minecraft.world.item.Items.PAPER);
        List<Item> large = List.of(
                net.minecraft.world.item.Items.STICK,
                net.minecraft.world.item.Items.PAPER,
                net.minecraft.world.item.Items.BOOK,
                net.minecraft.world.item.Items.STICK,
                net.minecraft.world.item.Items.BOOK,
                net.minecraft.world.item.Items.IRON_INGOT,
                net.minecraft.world.item.Items.PAPER,
                net.minecraft.world.item.Items.GOLD_INGOT,
                net.minecraft.world.item.Items.IRON_INGOT);
        ArrayDeque<RenderTask> pending = new ArrayDeque<>();
        pushInputsForRender(pending, small, 1);
        List<Item> smallOrder = new ArrayList<>();
        while (!pending.isEmpty()) smallOrder.add(pending.pop().item());
        pushInputsForRender(pending, large, 1);
        List<Item> largeOrder = new ArrayList<>();
        while (!pending.isEmpty()) largeOrder.add(pending.pop().item());
        return smallOrder.equals(List.of(net.minecraft.world.item.Items.STICK,
                        net.minecraft.world.item.Items.BOOK, net.minecraft.world.item.Items.PAPER))
                && largeOrder.equals(List.of(net.minecraft.world.item.Items.STICK,
                        net.minecraft.world.item.Items.BOOK, net.minecraft.world.item.Items.PAPER,
                        net.minecraft.world.item.Items.GOLD_INGOT,
                        net.minecraft.world.item.Items.IRON_INGOT));
    }

    /**
     * 使用显式栈按深度优先顺序渲染，避免超深配方链耗尽 Java 调用栈。
     * exit 任务负责回退当前路径；子节点逆序入栈以保持原有显示顺序。
     */
    /**
     * 树节点图标必须保留 TACZ gunId 等数据组件。
     *
     * <p>根目标本身带组件时优先用目标；通用 TACZ 物品没有 gunId 时退回当前
     * 配方的产物；真正的 RecipeStep 产物由 TaczResultResolver 补齐 id。</p>
     */
    private ItemStack displayStack(Item item, int depth, RecipeStep step) {
        return chooseDisplayStack(item, depth, rootDisplay, step);
    }

    private static ItemStack chooseDisplayStack(Item item, int depth, ItemStack rootDisplay,
                                                RecipeStep step) {
        if (depth == 0 && rootDisplay != null && !rootDisplay.isEmpty()
                && rootDisplay.getItem() == item && !rootDisplay.getComponentsPatch().isEmpty()) {
            return rootDisplay.copyWithCount(1);
        }
        if (step != null && step.result() != null && !step.result().isEmpty()) {
            return step.result().copyWithCount(1);
        }
        if (depth == 0 && rootDisplay != null && !rootDisplay.isEmpty()
                && rootDisplay.getItem() == item) {
            return rootDisplay.copyWithCount(1);
        }
        return new ItemStack(item);
    }

    /** 无头自检：目标组件优先、配方产物次之、裸物品最后。 */
    public static boolean displayStackSelfTest() {
        ItemStack root = new ItemStack(net.minecraft.world.item.Items.STONE, 5);
        root.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                Component.literal("TACZ target"));
        ItemStack kept = chooseDisplayStack(net.minecraft.world.item.Items.STONE, 0, root, null);
        if (kept.getCount() != 1 || !kept.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) {
            return false;
        }

        RecipeStep step = new RecipeStep("recursivecraft:selftest_display",
                new ItemStack(net.minecraft.world.item.Items.DIAMOND),
                List.of(Ingredient.of(net.minecraft.world.item.Items.DIRT)), "test");
        ItemStack fromRecipe = chooseDisplayStack(net.minecraft.world.item.Items.STONE, 0,
                new ItemStack(net.minecraft.world.item.Items.STONE), step);
        if (fromRecipe.getItem() != net.minecraft.world.item.Items.DIAMOND
                || fromRecipe.getCount() != 1) {
            return false;
        }

        ItemStack plain = chooseDisplayStack(net.minecraft.world.item.Items.STONE, 0,
                new ItemStack(net.minecraft.world.item.Items.STONE), null);
        return plain.getItem() == net.minecraft.world.item.Items.STONE && plain.getCount() == 1;
    }

    private void render(Item root, int depth, Set<Item> path, Set<Item> rendered) {
        ArrayDeque<RenderTask> pending = new ArrayDeque<>();
        pending.push(new RenderTask(root, depth, false));

        while (!pending.isEmpty()) {
            if (plan.lines.size() >= MAX_LINES) {
                plan.truncated = true;
                break;
            }

            RenderTask task = pending.pop();
            Item item = task.item();
            int currentDepth = task.depth();
            if (task.exit()) {
                path.remove(item);
                continue;
            }

            long total = demand.getOrDefault(item, 0L);
            long stock = countStock(item);
            if (cyclicItems.contains(item)) {
                addLine(currentDepth, Kind.CYCLE, name(item).append(
                                Component.literal(" × " + total).withStyle(ChatFormatting.WHITE))
                                .append(Component.literal("  ← 循环配方，停止展开")
                                        .withStyle(ChatFormatting.RED)),
                        displayStack(item, currentDepth, usedStep.get(item)), total, stock, "", 0, "", List.of());
                continue;
            }

            if (path.contains(item)) {
                addLine(currentDepth, Kind.CYCLE, name(item).append(
                                Component.literal(" × " + total).withStyle(ChatFormatting.WHITE))
                                .append(Component.literal("  ← 循环依赖，停止展开")
                                        .withStyle(ChatFormatting.RED)),
                        displayStack(item, currentDepth, usedStep.get(item)), total, stock, "", 0, "", List.of());
                continue;
            }

            boolean firstSight = rendered.add(item);
            if (!firstSight && currentDepth > 0) {
                if (usedStep.get(item) != null) {
                    addLine(currentDepth, Kind.REPEAT, name(item).append(
                                    Component.literal(" × " + total).withStyle(ChatFormatting.GRAY))
                                    .append(Component.literal("  ↑ 已合并计算")
                                            .withStyle(ChatFormatting.DARK_GRAY)),
                            displayStack(item, currentDepth, usedStep.get(item)), total, stock, "", 0, "", List.of());
                }
                continue;
            }

            long made = produced.getOrDefault(item, 0L);
            RecipeStep step = usedStep.get(item);
            if (step == null) {
                if (stock >= total && total > 0) {
                    addLine(currentDepth, currentDepth == 0 ? Kind.ROOT : Kind.STOCK,
                            name(item).append(Component.literal(" × " + total + "  ✓ 库存足够")
                                    .withStyle(ChatFormatting.GREEN)),
                            displayStack(item, currentDepth, usedStep.get(item)), total, stock, "", 0, "", List.of());
                } else {
                    long gap = total - stock;
                    addLine(currentDepth, currentDepth == 0 ? Kind.ROOT : Kind.BASE,
                            name(item).append(Component.literal(" × " + gap)
                                    .withStyle(ChatFormatting.YELLOW))
                                    .append(Component.literal("  ← 基础材料")
                                            .withStyle(ChatFormatting.DARK_GRAY)),
                            displayStack(item, currentDepth, usedStep.get(item)), gap, stock, "", 0, "", List.of());
                }
                continue;
            }

            long crafts = made / step.perCraft();
            List<RecipeOption> options = optionsFor(item, step);
            MutableComponent head = name(item).append(
                    Component.literal(" × " + total).withStyle(ChatFormatting.WHITE));
            head.append(Component.literal("  ← " + step.station() + " " + crafts + " 次")
                    .withStyle(ChatFormatting.DARK_AQUA));
            if (options.size() > 1) {
                int index = indexOf(options, step.id());
                head.append(Component.literal(" · 配方 " + (index + 1) + "/" + options.size())
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
            if (stock > 0) {
                head.append(Component.literal("（库存抵 " + Math.min(stock, total) + "）")
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
            addLine(currentDepth, currentDepth == 0 ? Kind.ROOT : Kind.CRAFT,
                    head, displayStack(item, currentDepth, usedStep.get(item)), total, stock, step.station(), crafts,
                    step.id(), options, step.perCraft(), ingredientsOf(item));

            path.add(item);
            pending.push(new RenderTask(item, currentDepth, true));

            // 同一配方里的重复输入槽只渲染一次；按槽位数量选择低分配/线性期望路径。
            pushInputsForRender(pending, expandInputs.getOrDefault(item, List.of()),
                    currentDepth + 1);
        }
    }

    private void summarize() {
        for (Map.Entry<Item, Long> e : demand.entrySet()) {
            Item item = e.getKey();
            long total = e.getValue();
            // 循环节点不是可采集/可准备的基础材料，不能混入材料清单；
            // 它已在配方树中以 CYCLE 明确展示，并由 plan.error 汇报。
            if (cyclicItems.contains(item)) continue;
            // 基础材料（没有可用配方）的总需求；中间产物的需求不算进来
            if (usedStep.get(item) == null && total > 0) {
                plan.baseDemand.merge(item, total, CraftPlanner::saturatingAdd);
            }
            long available = Math.min(availableFor(item), total);
            long made = produced.getOrDefault(item, 0L);
            long gap = remainingGap(total, available, made);
            if (gap > 0) {
                plan.baseNeeded.merge(item, gap, CraftPlanner::saturatingAdd);
            }
        }
        for (Map.Entry<Item, RecipeStep> e : usedStep.entrySet()) {
            RecipeStep step = e.getValue();
            long made = produced.getOrDefault(e.getKey(), 0L);
            long crafts = made / step.perCraft();
            if (crafts > 0) {
                plan.stationUses.merge(step.station(), crafts, CraftPlanner::saturatingAdd);
            }
        }
        for (Map.Entry<String, Long> e : plan.stationUses.entrySet()) {
            String fuel = fuelNote(e.getKey(), e.getValue());
            if (!fuel.isEmpty()) plan.stationFuel.put(e.getKey(), fuel);
        }
    }

    /**
     * 烧炼燃料估算，按煤炭计：
     * 熔炉 200 tick/个、高炉与烟熏炉 100 tick/个，煤炭 1600 tick。
     * 营火不需要燃料；合成/切石/锻造也不消耗。
     *
     * <p>只用于手动合成的心理预期，RS 自动合成由样板直接产出，不烧燃料。</p>
     */
    private static String fuelNote(String station, long crafts) {
        long perCoal = switch (station) {
            case "熔炉" -> 8;
            case "高炉", "烟熏炉" -> 16;
            default -> 0;
        };
        if (perCoal <= 0 || crafts <= 0) return "";
        long coal = ceilDivPositive(crafts, perCoal);
        return "燃料≈" + coal + " 煤炭";
    }

    // ------------------------------------------------------------------
    // 库存
    // ------------------------------------------------------------------

    private long countStock(Item item) {
        return stock.getOrDefault(item, 0L);
    }

    /**
     * 根目标数量表示“本次再合成多少”，已有同种物品不能抵扣本次展开；
     * 其它材料仍按库存抵扣。
     */
    private long availableFor(Item item) {
        return rootItems.contains(item) ? 0L : countStock(item);
    }

    // ------------------------------------------------------------------
    // 输出工具
    // ------------------------------------------------------------------

    private void addLine(int depth, Kind kind, Component text, ItemStack stack,
                         long total, long stock, String station, long crafts,
                         String recipeId, List<RecipeOption> recipeOptions) {
        addLine(depth, kind, text, stack, total, stock, station, crafts,
                recipeId, recipeOptions, 0, List.of());
    }

    private void addLine(int depth, Kind kind, Component text, ItemStack stack,
                         long total, long stock, String station, long crafts,
                         String recipeId, List<RecipeOption> recipeOptions,
                         int perCraft, List<ItemStack> ingredients) {
        if (plan.lines.size() >= MAX_LINES) {
            plan.truncated = true;
            return;
        }
        plan.lines.add(new Line(depth, kind, text, stack, total, stock, station, crafts,
                recipeId == null ? "" : recipeId,
                recipeOptions == null ? List.of() : recipeOptions,
                perCraft,
                ingredients == null ? List.of() : ingredients,
                usedStep.get(stack.getItem()) == null ? null : usedStep.get(stack.getItem()).machineTarget()));
    }

    /**
     * 这一配方每个槽位实际选中的原料，顺序与配方一致、重复槽位保留。
     *
     * <p>样板体检要靠它给出「这个样板该放什么」；原版配方的每个槽位都是 1 个，
     * 所以这里每个元素都只是一份物品，数量由槽位重复次数体现。</p>
     */
    private List<ItemStack> ingredientsOf(Item item) {
        List<Item> chosen = expandInputs.get(item);
        if (chosen == null || chosen.isEmpty()) return List.of();
        List<ItemStack> out = new ArrayList<>(chosen.size());
        for (Item input : chosen) out.add(new ItemStack(input));
        return out;
    }

    private static int indexOf(List<RecipeOption> options, String id) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).id().equals(id)) return i;
        }
        return 0;
    }

    private static MutableComponent name(Item item) {
        return new ItemStack(item).getHoverName().copy().withStyle(ChatFormatting.AQUA);
    }
}
