package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可选机器配方适配器。
 *
 * <p>模组集成层负责把机器当前输入/输出和可执行配方转换为统一快照。
 * 此接口不直接执行机器操作；递归规划器只读取配方描述，提交阶段另行授权。</p>
 */
public final class MachineRecipeAdapterRegistry {
    public record Ingredient(List<ItemStack> alternatives, int count) {
        public Ingredient {
            alternatives = alternatives == null ? List.of()
                    : alternatives.stream().map(ItemStack::copy).toList();
            count = Math.max(1, count);
        }
        @Override
        public List<ItemStack> alternatives() {
            return alternatives.stream().map(ItemStack::copy).toList();
        }
    }

    public record Recipe(ResourceLocation id, List<Ingredient> ingredients,
                         List<ItemStack> results, int durationTicks) {
        public Recipe {
            ingredients = ingredients == null ? List.of() : List.copyOf(ingredients);
            results = results == null ? List.of() : results.stream().map(ItemStack::copy).toList();
            durationTicks = Math.max(0, durationTicks);
        }
        @Override
        public List<ItemStack> results() {
            return results.stream().map(ItemStack::copy).toList();
        }
    }

    public record MachineSnapshot(List<ItemStack> inputs, List<ItemStack> outputs,
                                  int progress, int totalProgress, boolean active,
                                  List<Recipe> availableRecipes, List<String> details) {
        public MachineSnapshot(List<ItemStack> inputs, List<ItemStack> outputs, int progress,
                               int totalProgress, boolean active, List<Recipe> availableRecipes) {
            this(inputs, outputs, progress, totalProgress, active, availableRecipes, List.of());
        }
        public MachineSnapshot {
            inputs = copy(inputs);
            outputs = copy(outputs);
            availableRecipes = availableRecipes == null ? List.of() : List.copyOf(availableRecipes);
            details = details == null ? List.of() : List.copyOf(details);
            progress = Math.max(0, progress);
            totalProgress = Math.max(0, totalProgress);
        }
        @Override
        public List<ItemStack> inputs() {
            return copy(inputs);
        }
        @Override
        public List<ItemStack> outputs() {
            return copy(outputs);
        }
        private static List<ItemStack> copy(List<ItemStack> stacks) {
            return stacks == null ? List.of() : stacks.stream().map(ItemStack::copy).toList();
        }
    }

    @FunctionalInterface
    public interface Adapter {
        MachineSnapshot inspect(ServerPlayer player, ServerLevel level, BlockPos pos,
                                BlockEntity blockEntity);
    }

    private static final Map<ResourceLocation, Adapter> ADAPTERS = new ConcurrentHashMap<>();

    private MachineRecipeAdapterRegistry() {}

    public static void register(ResourceLocation blockId, Adapter adapter) {
        if (blockId == null || adapter == null) throw new IllegalArgumentException("adapter arguments");
        ADAPTERS.put(blockId, adapter);
    }

    public static boolean supports(ResourceLocation blockId) {
        return blockId != null && ADAPTERS.containsKey(blockId);
    }

    public static MachineSnapshot inspect(ServerPlayer player, ServerLevel level, BlockPos pos,
                                          ResourceLocation blockId, BlockEntity blockEntity) {
        Adapter adapter = ADAPTERS.get(blockId);
        return adapter == null ? null : adapter.inspect(player, level, pos, blockEntity);
    }
}
