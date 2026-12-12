package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.autocrafting.AutocraftingNetworkComponent;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.api.storage.Storage;
import com.refinedmods.refinedstorage.common.autocrafting.CraftingPatternState;
import com.refinedmods.refinedstorage.common.autocrafting.PatternState;
import com.refinedmods.refinedstorage.common.autocrafting.autocrafter.AutocrafterBlockEntity;
import com.refinedmods.refinedstorage.common.autocrafting.patterngrid.PatternType;
import com.refinedmods.refinedstorage.common.content.DataComponents;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 仅用于无头自检：往 RS 自动合成器里注入一个真实样板。
 *
 * <p>正常玩法下样板由玩家在样板终端编码；无头环境没有玩家，只能直接构造
 * 样板物品并塞进自动合成器的样板槽。这里用到了 RS 的内部类
 * （{@code AutocrafterBlockEntity#getPatternContainer} 是包级私有），
 * 因此单独隔离在本类中，且只在 {@code -Drecursivecraft.selftest=true} 时被调用。</p>
 *
 * <p>注入的样板是「1 原木 → 4 木板」（原版无序配方），
 * 用来验证 {@code ensureTask} 的 <b>成功分支</b>——这正是生产代码里最需要确认的路径。</p>
 */
public final class RsPatternProbe {

    private RsPatternProbe() {}

    /**
     * 注入样板。
     *
     * @return 人类可读的结果
     */
    public static String inject(Level level, BlockPos crafterPos) {
        try {
            BlockEntity be = level.getBlockEntity(crafterPos);
            if (!(be instanceof AutocrafterBlockEntity crafter)) {
                return "crafter=" + (be == null ? "null" : be.getClass().getSimpleName());
            }

            Method getter = AutocrafterBlockEntity.class.getDeclaredMethod("getPatternContainer");
            getter.setAccessible(true);
            Container patterns = (Container) getter.invoke(be);

            Item patternItem = BuiltInRegistries.ITEM.get(
                    ResourceLocation.parse("refinedstorage:pattern"));
            if (patternItem == Items.AIR) return "patternItem=missing";

            ItemStack stack = new ItemStack(patternItem);
            stack.set(DataComponents.INSTANCE.getPatternState(),
                    new PatternState(UUID.randomUUID(), PatternType.CRAFTING));
            stack.set(DataComponents.INSTANCE.getCraftingPatternState(),
                    new CraftingPatternState(false,
                            CraftingInput.ofPositioned(1, 1, List.of(new ItemStack(Items.OAK_LOG)))));

            patterns.setItem(0, stack);
            ItemStack stored = patterns.getItem(0);


            java.util.Optional<com.refinedmods.refinedstorage.api.autocrafting.Pattern> resolved =
                    com.refinedmods.refinedstorage.common.api.RefinedStorageApi.INSTANCE
                            .getPattern(stored, level);

            return "resolved=" + (resolved.isPresent()
                    ? resolved.get().layout().outputs()
                    : "empty") + ", " + nodeDiag(crafter);
        } catch (Throwable t) {
            return "failed: " + t.getClass().getSimpleName() + "(" + t.getMessage() + ")";
        }
    }

    /**
     * 在该自动合成器所属的网络上提交一次真实合成，并检查任务是否入队、能否取消。
     *
     * <p>无头环境里自动合成器自成一个网络（方块摆放不触发线缆连通），所以这里直接用它
     * 自己的网络对象，而不走「按位置扫描」——后者会优先选中有存储的那个网络。</p>
     */
    public static String probe(Level level, BlockPos crafterPos, Item output, long amount) {
        try {
            BlockEntity be = level.getBlockEntity(crafterPos);
            if (!(be instanceof AutocrafterBlockEntity crafter)) return "crafter=null";

            Network network = RsNetworks.at(level, crafterPos);
            if (network == null) return "network=null";
            AutocraftingNetworkComponent component =
                    network.getComponent(AutocraftingNetworkComponent.class);
            if (component == null) return "component=null";

            // 自动合成器自成网络时没有任何存储源，insert 会返回 0。
            // 这里挂一个内存存储，让「材料齐备」的路径也能被真实计算到。
            StorageNetworkComponent storage =
                    network.getComponent(StorageNetworkComponent.class);
            ProbeStorage probeStorage = new ProbeStorage();
            long before = -1;
            long inserted = -1;
            long after = -1;
            if (storage != null) {
                storage.addSource(probeStorage);
                storage.sortSources();
                before = storage.getStored();
                // 必须走 storage.insert：它会同时更新 RootStorageImpl 的缓存索引。
                // 直接往 probeStorage 塞数据，get()/计算器都看不到。
                inserted = storage.insert(
                        new ItemResource(Items.OAK_LOG), 1L, Action.EXECUTE, Actor.EMPTY);
                after = storage.getStored();
            }
            long networkSeesLog = storage == null ? -1
                    : storage.get(new ItemResource(Items.OAK_LOG));

            int patterns = component.getPatterns().size();

            // 先预演：这是 0.5 新增的路径，顺便能解释「为什么提交失败」
            com.slvniubi1.recursivecraft.autocraft.AutocraftPreview preview =
                    RefinedStorageAutocrafting.previewBlockingOn(network, output, amount, 3000L);
            StringBuilder previewText = new StringBuilder(preview.type().name());
            if (preview.maxAmount() >= 0) {
                previewText.append("(max=").append(preview.maxAmount()).append(")");
            }
            for (com.slvniubi1.recursivecraft.autocraft.AutocraftPreview.Entry e
                    : preview.entries()) {
                previewText.append(" [").append(e.label())
                        .append(" a=").append(e.available())
                        .append(" m=").append(e.missing())
                        .append(" c=").append(e.toCraft()).append("]");
            }

            if (!(level instanceof ServerLevel serverLevel)) {
                return "patternless probe requires ServerLevel";
            }
            AutocraftResult result = RefinedStorageAutocrafting.submitOn(
                    network, serverLevel, output, amount, Actor.EMPTY);
            int tasks = component.getStatuses().size();

            StringBuilder states = new StringBuilder();
            component.getStatuses().forEach(status -> {
                if (states.length() > 0) states.append(",");
                states.append(status.state().name()).append(":")
                        .append((int) status.percentageCompleted()).append("%");
            });

            int cancelled = tasks;
            if (tasks > 0) component.cancelAll();
            if (storage != null) storage.removeSource(probeStorage);

            return "patterns=" + patterns
                    + ", storageBefore=" + before
                    + ", insertedLog=" + inserted
                    + ", storageAfter=" + after
                    + ", networkSeesLog=" + networkSeesLog
                    + ", preview=" + previewText
                    + ", submit=" + result.status()
                    + (result.detail().isEmpty() ? "" : "(" + result.detail() + ")")
                    + ", tasks=" + tasks
                    + (states.length() == 0 ? "" : "[" + states + "]")
                    + ", cancelled=" + cancelled;
        } catch (Throwable t) {
            return "failed: " + t.getClass().getSimpleName() + "(" + t.getMessage() + ")";
        }
    }

    /** 输出各方块所属网络的拓扑，用于定位「谁没连上谁」 */
    public static String topology(Level level, BlockPos... positions) {
        StringBuilder out = new StringBuilder();
        for (BlockPos pos : positions) {
            if (out.length() > 0) out.append(" | ");
            Network network = RsNetworks.at(level, pos);
            if (network == null) {
                out.append(pos.toShortString()).append("=null");
                continue;
            }
            StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
            long items = storage == null ? -1 : storage.getAll().stream()
                    .mapToLong(com.refinedmods.refinedstorage.api.resource.ResourceAmount::amount).sum();
            AutocraftingNetworkComponent autocrafting =
                    network.getComponent(AutocraftingNetworkComponent.class);
            int patterns = autocrafting == null ? -1 : autocrafting.getPatterns().size();
            out.append(pos.toShortString()).append("=n").append(System.identityHashCode(network))
                    .append("(items=").append(items).append(",patterns=").append(patterns).append(")");
        }
        return out.toString();
    }

    /** 读取节点内部状态，用于确认样板确实进了节点 */
    private static String nodeDiag(AutocrafterBlockEntity be) {
        try {
            Field nodeField = null;
            Class<?> c = be.getClass();
            while (c != null && nodeField == null) {
                try {
                    nodeField = c.getDeclaredField("mainNetworkNode");
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
            if (nodeField == null) return "nodeField=missing";
            nodeField.setAccessible(true);
            Object node = nodeField.get(be);
            if (node == null) return "node=null";

            Field patternsField = node.getClass().getDeclaredField("patterns");
            patternsField.setAccessible(true);
            Object[] patterns = (Object[]) patternsField.get(node);
            Field parentsField = node.getClass().getDeclaredField("parents");
            parentsField.setAccessible(true);
            java.util.Set<?> parents = (java.util.Set<?>) parentsField.get(node);

            boolean slot0 = patterns.length > 0 && patterns[0] != null;
            return "slot0=" + slot0 + ", parents=" + parents.size();
        } catch (Throwable t) {
            return "diagFailed:" + t.getClass().getSimpleName();
        }
    }

    /**
     * 自检专用的内存存储源。
     *
     * <p>无头环境里自动合成器自成网络、没有任何存储方块，导致
     * {@code StorageNetworkComponent.insert} 永远返回 0，「材料齐备」这条分支
     * 无法被走到。通过 {@code RootStorage.addSource} 挂一个最小实现，
     * 就能让 RS 的计算器真正读到库存。</p>
     *
     * <p>只在自检路径创建，且用完立即 {@code removeSource}，不参与生产逻辑。</p>
     */
    private static final class ProbeStorage implements Storage {

        private final java.util.Map<com.refinedmods.refinedstorage.api.resource.ResourceKey, Long>
                contents = new java.util.HashMap<>();

        @Override
        public Collection<ResourceAmount> getAll() {
            List<ResourceAmount> out = new java.util.ArrayList<>(contents.size());
            contents.forEach((key, amount) -> out.add(new ResourceAmount(key, amount)));
            return out;
        }

        @Override
        public long getStored() {
            long total = 0;
            for (long amount : contents.values()) total += amount;
            return total;
        }

        @Override
        public long insert(com.refinedmods.refinedstorage.api.resource.ResourceKey resource,
                           long amount, Action action, Actor actor) {
            if (amount <= 0) return 0;
            if (action == Action.EXECUTE) contents.merge(resource, amount, Long::sum);
            return amount;
        }

        @Override
        public long extract(com.refinedmods.refinedstorage.api.resource.ResourceKey resource,
                            long amount, Action action, Actor actor) {
            long have = contents.getOrDefault(resource, 0L);
            long taken = Math.min(have, Math.max(0, amount));
            if (taken > 0 && action == Action.EXECUTE) {
                long left = have - taken;
                if (left == 0) contents.remove(resource);
                else contents.put(resource, left);
            }
            return taken;
        }
    }
}
