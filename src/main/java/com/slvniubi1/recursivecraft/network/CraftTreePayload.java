package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.RecipeOption;
import com.slvniubi1.recursivecraft.stock.ExternalStock;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 服务端算完整棵合成树后，一次性发给客户端渲染。
 *
 * <p>0.9：每个合成节点带「RS 样板」标记（1 有 / 0 没有 / -1 未知），
 * 界面据此提示哪些步骤没法全自动。</p>
 *
 * <p>0.10：新增 {@code targets} 与 {@code list}。普通树只有一个目标；
 * 合成清单是多目标合并树，{@code targets} 是清单里的每一项，
 * 界面按它显示标题、逐项删除、整体提交。</p>
 *
 * <p>0.11：每个合成节点带上 {@code recipeId} 与候选列表，界面据此显示
 * 「配方 2/5」并循环切换；候选描述是 Component，由客户端按自己的语言渲染。</p>
 *
 * <p>0.13：{@code stockSources} 记录这张库存快照由哪些网络组成。多于一条时
 * 界面显示「聚合 N 网络」，悬停库存行还能看到每张网络的规模。</p>
 *
 * <p>0.15：合成节点额外带 {@code perCraft}（每次产出几个）与 {@code ingredients}
 * （每个槽位选中的原料），样板体检据此给出「这个样板该放什么」。</p>
 *
 * <p>0.17：{@code choices} 回带服务端存档里生效的手动配方选择，客户端据此恢复会话状态，
 * 不再因为关窗或重启丢掉换过的配方。</p>
 */
public record CraftTreePayload(ItemStack target, int count, String stockLabel,
                               List<Entry> entries, List<BaseEntry> bases,
                               List<StationEntry> stations, boolean truncated,
                               int craftSteps, int patternedSteps,
                               List<TargetEntry> targets, boolean list,
                               List<StockSource> stockSources, List<Choice> choices)
        implements CustomPacketPayload {

    public static final Type<CraftTreePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "craft_tree"));

    /** 手写编解码，避免 composite 的参数上限，也方便以后加字段 */
    public static final StreamCodec<RegistryFriendlyByteBuf, CraftTreePayload> CODEC =
            StreamCodec.of(CraftTreePayload::encode, CraftTreePayload::decode);

    /**
     * 一行树节点，kind 对应 {@link CraftPlanner.Kind} 的 ordinal。
     *
     * <p>{@code recipeId} 是这一行当前使用的配方，{@code recipes} 是全部候选
     * （只有多于一条时才有内容）。两者一起让界面能显示「配方 2/5」并循环切换。</p>
     */
    public record Entry(int depth, int kind, ItemStack stack,
                        long total, long stock, String station, long crafts,
                        byte pattern, String recipeId, List<RecipeOption> recipes,
                        int perCraft, List<ItemStack> ingredients,
                        com.slvniubi1.recursivecraft.plan.RecipeStep.MachineTarget machineTarget) {

        public boolean switchable() {
            return recipes != null && recipes.size() > 1;
        }
    }

    public record BaseEntry(ItemStack stack, long amount) {}

    public record StationEntry(String name, long crafts, String fuel) {}

    /** 清单里的一项（普通树只有一个） */
    public record TargetEntry(ItemStack stack, int count) {}

    /** 一个库存来源的规模摘要（0.13） */
    public record StockSource(String label, int kinds, long total) {}

    /** 一条生效中的手动配方选择（0.17），由服务端从存档回传 */
    public record Choice(ItemStack item, String recipeId) {}

    /** 这次规划是否真的合并了多张网络 */
    public boolean aggregated() {
        return stockSources != null && stockSources.size() > 1;
    }

    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_TARGETS = 64;
    private static final int MAX_RECIPES = 64;
    private static final int MAX_SOURCES = 8;
    /** 单个合成节点的原料槽上限；原版配方最多 9 个槽，留些余量给模组配方 */
    private static final int MAX_INGREDIENTS = 32;
    private static final int MAX_CHOICES = 128;

    /** 样板状态：查询不到（不显示标记） */
    public static final byte PATTERN_UNKNOWN = -1;
    public static final byte PATTERN_NONE = 0;
    public static final byte PATTERN_READY = 1;

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static CraftTreePayload from(CraftPlanner.Plan plan, ItemStack target, int count) {
        return from(plan, target, count, null);
    }

    /**
     * @param patterned 网络里已有样板的物品集合；{@code null} 表示没查到，界面不显示标记
     */
    public static CraftTreePayload from(CraftPlanner.Plan plan, ItemStack target, int count,
                                        Set<Item> patterned) {
        return from(plan, target, count, patterned, null);
    }

    /**
     * @param patterned 网络里已有样板的物品集合；{@code null} 表示没查到，界面不显示标记
     * @param stock     本次规划用的外部库存；{@code null} 表示只算背包
     */
    public static CraftTreePayload from(CraftPlanner.Plan plan, ItemStack target, int count,
                                        Set<Item> patterned, ExternalStock stock) {
        return from(plan, target, count, patterned, stock, List.of());
    }

    /** 0.17：带上服务端存档里生效的配方选择，客户端据此恢复会话状态。 */
    public static CraftTreePayload from(CraftPlanner.Plan plan, ItemStack target, int count,
                                        Set<Item> patterned, ExternalStock stock,
                                        List<Choice> choices) {
        return build(plan, target, count, List.of(new TargetEntry(target.copy(), count)),
                patterned, false, stock, choices);
    }

    /** 清单树：多根合并，{@code targets} 顺序与玩家清单一致。 */
    public static CraftTreePayload fromList(CraftPlanner.Plan plan, List<ItemStack> targets,
                                            Set<Item> patterned) {
        return fromList(plan, targets, patterned, null);
    }

    public static CraftTreePayload fromList(CraftPlanner.Plan plan, List<ItemStack> targets,
                                            Set<Item> patterned, ExternalStock stock) {
        return fromList(plan, targets, patterned, stock, List.of());
    }

    public static CraftTreePayload fromList(CraftPlanner.Plan plan, List<ItemStack> targets,
                                            Set<Item> patterned, ExternalStock stock,
                                            List<Choice> choices) {
        List<TargetEntry> entries = new ArrayList<>(targets.size());
        for (ItemStack target : targets) {
            entries.add(new TargetEntry(target.copy(), target.getCount()));
        }
        ItemStack first = targets.isEmpty() ? ItemStack.EMPTY : targets.get(0).copy();
        int count = targets.isEmpty() ? 0 : targets.get(0).getCount();
        return build(plan, first, count, entries, patterned, true, stock, choices);
    }

    /** 清单为空时也要给客户端一个界面，告诉玩家怎么往里加东西。 */
    public static CraftTreePayload emptyList() {
        return new CraftTreePayload(ItemStack.EMPTY, 0, "", List.of(), List.of(), List.of(),
                false, 0, -1, List.of(), true, List.of(), List.of());
    }

    private static CraftTreePayload build(CraftPlanner.Plan plan, ItemStack target, int count,
                                          List<TargetEntry> targets, Set<Item> patterned,
                                          boolean list, ExternalStock stock, List<Choice> choices) {
        List<Entry> entries = new ArrayList<>(plan.lines.size());
        int patternedSteps = 0;
        for (CraftPlanner.Line line : plan.lines) {
            byte pattern = PATTERN_UNKNOWN;
            // 没有工作站的根节点是纯基础材料，不该问「有没有样板」
            boolean realCraft = isCraftNode(line.kind()) && !line.station().isEmpty();
            if (patterned != null && realCraft) {
                pattern = patterned.contains(line.stack().getItem()) ? PATTERN_READY : PATTERN_NONE;
                if (pattern == PATTERN_READY) patternedSteps++;
            }
            entries.add(new Entry(line.depth(), line.kind().ordinal(), line.stack().copy(),
                    line.total(), line.stock(), line.station(), line.crafts(), pattern,
                    line.recipeId(), line.recipeOptions(), line.perCraft(),
                    copyStacks(line.ingredients()), line.machineTarget()));
        }

        List<BaseEntry> bases = new ArrayList<>(plan.baseNeeded.size());
        plan.baseNeeded.forEach((item, amount) ->
                bases.add(new BaseEntry(new ItemStack(item), amount)));

        List<StationEntry> stations = new ArrayList<>(plan.stationUses.size());
        plan.stationUses.forEach((name, crafts) ->
                stations.add(new StationEntry(name, crafts,
                        plan.stationFuel.getOrDefault(name, ""))));

        // 汇总只统计真正出现在树里的合成节点，截断后也能对齐
        List<StockSource> stockSources = new ArrayList<>();
        if (stock != null) {
            for (ExternalStock.Source source : stock.sources()) {
                if (stockSources.size() >= MAX_SOURCES) break;
                stockSources.add(new StockSource(source.label(), source.kinds(), source.total()));
            }
        }

        List<Choice> effective = new ArrayList<>();
        if (choices != null) {
            for (Choice choice : choices) {
                if (choice == null || choice.item() == null || choice.item().isEmpty()) continue;
                effective.add(new Choice(choice.item().copy(), choice.recipeId()));
                if (effective.size() >= MAX_CHOICES) break;
            }
        }

        return new CraftTreePayload(target.copy(), count, plan.stockLabel,
                entries, bases, stations, plan.truncated,
                craftedCount(entries),
                patterned == null ? -1 : patternedSteps,
                targets, list, stockSources, List.copyOf(effective));
    }

    private static List<ItemStack> copyStacks(List<ItemStack> stacks) {
        if (stacks == null || stacks.isEmpty()) return List.of();
        List<ItemStack> out = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) out.add(stack.copy());
        return out;
    }

    private static int craftedCount(List<Entry> entries) {
        int n = 0;
        for (Entry e : entries) {
            if ((e.kind() == CraftPlanner.Kind.ROOT.ordinal()
                    || e.kind() == CraftPlanner.Kind.CRAFT.ordinal())
                    && !e.station().isEmpty()) {
                n++;
            }
        }
        return n;
    }

    private static boolean isCraftNode(CraftPlanner.Kind kind) {
        return kind == CraftPlanner.Kind.ROOT || kind == CraftPlanner.Kind.CRAFT;
    }

    private static void encode(RegistryFriendlyByteBuf buf, CraftTreePayload p) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.target);
        buf.writeVarInt(p.count);
        buf.writeUtf(p.stockLabel);
        buf.writeBoolean(p.truncated);
        buf.writeVarInt(p.craftSteps);
        buf.writeVarInt(p.patternedSteps);
        buf.writeBoolean(p.list);

        buf.writeVarInt(p.entries.size());
        for (Entry e : p.entries) {
            buf.writeVarInt(e.depth);
            buf.writeVarInt(e.kind);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, e.stack);
            buf.writeVarLong(e.total);
            buf.writeVarLong(e.stock);
            buf.writeUtf(e.station);
            buf.writeVarLong(e.crafts);
            buf.writeByte(e.pattern);
            buf.writeUtf(e.recipeId());
            List<RecipeOption> recipes = e.recipes() == null ? List.of() : e.recipes();
            buf.writeVarInt(recipes.size());
            for (RecipeOption option : recipes) {
                buf.writeUtf(option.id(), 256);
                ComponentSerialization.STREAM_CODEC.encode(buf, option.label());
            }
            // 0.15：样板体检需要知道每次产出几个、每个槽位放什么
            buf.writeVarInt(Math.max(0, e.perCraft));
            List<ItemStack> ingredients = e.ingredients() == null ? List.of() : e.ingredients();
            buf.writeVarInt(ingredients.size());
            for (ItemStack ingredient : ingredients) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, ingredient);
            }
            writeMachineTarget(buf, e.machineTarget());
        }

        buf.writeVarInt(p.bases.size());
        for (BaseEntry b : p.bases) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, b.stack);
            buf.writeVarLong(b.amount);
        }

        buf.writeVarInt(p.stations.size());
        for (StationEntry s : p.stations) {
            buf.writeUtf(s.name());
            buf.writeVarLong(s.crafts());
            buf.writeUtf(s.fuel());
        }

        buf.writeVarInt(p.targets.size());
        for (TargetEntry t : p.targets) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, t.stack());
            buf.writeVarInt(t.count());
        }

        List<StockSource> sources = p.stockSources == null ? List.of() : p.stockSources;
        buf.writeVarInt(sources.size());
        for (StockSource source : sources) {
            buf.writeUtf(source.label());
            buf.writeVarInt(source.kinds());
            buf.writeVarLong(source.total());
        }

        // 0.17：服务端存档里生效的手动配方选择
        List<Choice> choices = p.choices == null ? List.of() : p.choices;
        buf.writeVarInt(choices.size());
        for (Choice choice : choices) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, choice.item());
            buf.writeUtf(choice.recipeId(), 256);
        }
    }

    private static CraftTreePayload decode(RegistryFriendlyByteBuf buf) {
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = buf.readVarInt();
        String stockLabel = buf.readUtf();
        boolean truncated = buf.readBoolean();
        int craftSteps = buf.readVarInt();
        int patternedSteps = buf.readVarInt();
        boolean list = buf.readBoolean();

        int entryCount = checkSize(buf.readVarInt(), "entries", MAX_ENTRIES);
        List<Entry> entries = new ArrayList<>(entryCount);
        for (int i = 0; i < entryCount; i++) {
            int depth = buf.readVarInt();
            int kind = buf.readVarInt();
            ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            long total = buf.readVarLong();
            long stock = buf.readVarLong();
            String station = buf.readUtf();
            long crafts = buf.readVarLong();
            byte pattern = buf.readByte();
            String recipeId = buf.readUtf(256);
            int recipeCount = checkSize(buf.readVarInt(), "recipes", MAX_RECIPES);
            List<RecipeOption> recipes = recipeCount == 0 ? List.of() : new ArrayList<>(recipeCount);
            for (int r = 0; r < recipeCount; r++) {
                String optionId = buf.readUtf(256);
                recipes.add(new RecipeOption(optionId,
                        ComponentSerialization.STREAM_CODEC.decode(buf)));
            }
            int perCraft = Math.max(0, buf.readVarInt());
            int ingredientCount = checkSize(buf.readVarInt(), "ingredients", MAX_INGREDIENTS);
            List<ItemStack> ingredients = ingredientCount == 0
                    ? List.of() : new ArrayList<>(ingredientCount);
            for (int ing = 0; ing < ingredientCount; ing++) {
                ingredients.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
            }
            var machineTarget = readMachineTarget(buf);
            entries.add(new Entry(depth, kind, stack, total, stock, station, crafts, pattern,
                    recipeId, recipes, perCraft, ingredients, machineTarget));
        }

        int baseCount = checkSize(buf.readVarInt(), "bases", MAX_ENTRIES);
        List<BaseEntry> bases = new ArrayList<>(baseCount);
        for (int i = 0; i < baseCount; i++) {
            bases.add(new BaseEntry(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarLong()));
        }

        int stationCount = checkSize(buf.readVarInt(), "stations", MAX_ENTRIES);
        List<StationEntry> stations = new ArrayList<>(stationCount);
        for (int i = 0; i < stationCount; i++) {
            stations.add(new StationEntry(buf.readUtf(), buf.readVarLong(), buf.readUtf()));
        }

        int targetCount = checkSize(buf.readVarInt(), "targets", MAX_TARGETS);
        List<TargetEntry> targets = new ArrayList<>(targetCount);
        for (int i = 0; i < targetCount; i++) {
            ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            targets.add(new TargetEntry(stack, buf.readVarInt()));
        }

        int sourceCount = checkSize(buf.readVarInt(), "stock sources", MAX_SOURCES);
        List<StockSource> sources = new ArrayList<>(sourceCount);
        for (int i = 0; i < sourceCount; i++) {
            sources.add(new StockSource(buf.readUtf(), buf.readVarInt(), buf.readVarLong()));
        }

        int choiceCount = checkSize(buf.readVarInt(), "recipe choices", MAX_CHOICES);
        List<Choice> choices = new ArrayList<>(choiceCount);
        for (int i = 0; i < choiceCount; i++) {
            ItemStack item = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            choices.add(new Choice(item, buf.readUtf(256)));
        }

        return new CraftTreePayload(target, count, stockLabel, entries, bases, stations,
                truncated, craftSteps, patternedSteps, targets, list, sources, choices);
    }

    private static void writeMachineTarget(RegistryFriendlyByteBuf buf,
                                           com.slvniubi1.recursivecraft.plan.RecipeStep.MachineTarget target) {
        buf.writeBoolean(target != null);
        if (target == null) return;
        buf.writeUtf(target.name(), 256);
        buf.writeResourceLocation(target.dimension());
        buf.writeBlockPos(target.pos());
        buf.writeResourceLocation(target.blockId());
    }

    private static com.slvniubi1.recursivecraft.plan.RecipeStep.MachineTarget readMachineTarget(
            RegistryFriendlyByteBuf buf) {
        if (!buf.readBoolean()) return null;
        String name = buf.readUtf(256);
        ResourceLocation dimension = buf.readResourceLocation();
        BlockPos pos = buf.readBlockPos();
        ResourceLocation blockId = buf.readResourceLocation();
        return new com.slvniubi1.recursivecraft.plan.RecipeStep.MachineTarget(
                name, dimension, pos, blockId);
    }

    private static int checkSize(int size, String what, int max) {
        if (size < 0 || size > max) {
            throw new DecoderException("Invalid craft tree " + what + " size: " + size);
        }
        return size;
    }
}
