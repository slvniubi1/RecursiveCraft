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

/** Read-only machine recipe and state adapter registry. */
public final class MachineRecipeAdapterRegistry {
    public enum ActivityState {
        RUNNING,
        IDLE,
        UNKNOWN
    }

    public record Ingredient(List<ItemStack> alternatives, int count) {
        public Ingredient {
            if (count < 1 || count > 64) {
                throw new IllegalArgumentException("机器配方原料数量必须在 1..64 之间");
            }
            if (alternatives == null) {
                alternatives = List.of();
            } else {
                if (alternatives.size() > 64) {
                    throw new IllegalArgumentException("机器配方候选原料超过 64 项");
                }
                var copied = new java.util.ArrayList<ItemStack>(alternatives.size());
                for (ItemStack stack : alternatives) {
                    if (stack == null) {
                        throw new IllegalArgumentException("机器配方候选原料包含 null");
                    }
                    if (!stack.isEmpty()) copied.add(stack.copy());
                }
                alternatives = List.copyOf(copied);
            }
        }
        @Override
        public List<ItemStack> alternatives() {
            return alternatives.stream().map(ItemStack::copy).toList();
        }
    }

    public record Recipe(ResourceLocation id, List<Ingredient> ingredients,
                         List<ItemStack> results, int durationTicks) {
        public Recipe {
            if (id == null) throw new IllegalArgumentException("recipe id");
            if (durationTicks < 0) throw new IllegalArgumentException("机器配方耗时不能为负数");
            if (ingredients == null) {
                ingredients = List.of();
            } else {
                if (ingredients.size() > 64) {
                    throw new IllegalArgumentException("机器配方原料槽超过 64 项");
                }
                if (ingredients.stream().anyMatch(java.util.Objects::isNull)) {
                    throw new IllegalArgumentException("机器配方原料槽包含 null");
                }
                ingredients = List.copyOf(ingredients);
            }
            if (results == null) {
                results = List.of();
            } else {
                if (results.size() > 16) {
                    throw new IllegalArgumentException("机器配方产物超过 16 项");
                }
                var copied = new java.util.ArrayList<ItemStack>(results.size());
                for (ItemStack stack : results) {
                    if (stack == null) throw new IllegalArgumentException("机器配方产物包含 null");
                    if (!stack.isEmpty()) copied.add(stack.copy());
                }
                results = List.copyOf(copied);
            }
        }
        @Override
        public List<ItemStack> results() {
            return results.stream().map(ItemStack::copy).toList();
        }
    }

    public record MachineSnapshot(List<ItemStack> inputs, List<ItemStack> outputs,
                                  int progress, int totalProgress, boolean active,
                                  List<Recipe> availableRecipes, List<String> details,
                                  ActivityState activityState) {
        public MachineSnapshot(List<ItemStack> inputs, List<ItemStack> outputs, int progress,
                               int totalProgress, boolean active, List<Recipe> availableRecipes) {
            this(inputs, outputs, progress, totalProgress, active, availableRecipes, List.of(),
                    active ? ActivityState.RUNNING : ActivityState.IDLE);
        }

        public MachineSnapshot(List<ItemStack> inputs, List<ItemStack> outputs, int progress,
                               int totalProgress, boolean active, List<Recipe> availableRecipes,
                               List<String> details) {
            this(inputs, outputs, progress, totalProgress, active, availableRecipes, details,
                    active ? ActivityState.RUNNING : ActivityState.IDLE);
        }

        public MachineSnapshot {
            inputs = copy(inputs);
            outputs = copy(outputs);
            if (availableRecipes == null) {
                availableRecipes = List.of();
            } else {
                if (availableRecipes.size() > 256) {
                    throw new IllegalArgumentException("机器可用配方超过 256 项");
                }
                if (availableRecipes.stream().anyMatch(java.util.Objects::isNull)) {
                    throw new IllegalArgumentException("机器可用配方列表包含 null");
                }
                availableRecipes = List.copyOf(availableRecipes);
            }
            if (details == null) {
                details = List.of();
            } else {
                if (details.size() > 256) {
                    throw new IllegalArgumentException("机器详情超过 256 行");
                }
                if (details.stream().anyMatch(java.util.Objects::isNull)) {
                    throw new IllegalArgumentException("机器详情包含 null");
                }
                details = List.copyOf(details);
            }
            progress = Math.max(0, progress);
            totalProgress = Math.max(0, totalProgress);
            if (activityState == null) activityState = ActivityState.UNKNOWN;
        }

        @Override
        public List<ItemStack> inputs() { return copy(inputs); }
        @Override
        public List<ItemStack> outputs() { return copy(outputs); }

        private static List<ItemStack> copy(List<ItemStack> stacks) {
            if (stacks == null) return List.of();
            if (stacks.size() > 64) {
                throw new IllegalArgumentException("机器快照物品堆栈超过 64 项");
            }
            var copied = new java.util.ArrayList<ItemStack>(stacks.size());
            for (ItemStack stack : stacks) {
                if (stack == null) {
                    throw new IllegalArgumentException("机器快照包含 null 物品堆栈");
                }
                if (!stack.isEmpty()) copied.add(stack.copy());
            }
            return List.copyOf(copied);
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
