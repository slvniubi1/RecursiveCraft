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
            alternatives = alternatives == null ? List.of()
                    : alternatives.stream().filter(stack -> stack != null && !stack.isEmpty())
                            .map(ItemStack::copy).toList();
            count = Math.max(1, Math.min(64, count));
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
            ingredients = ingredients == null ? List.of()
                    : ingredients.stream().filter(ingredient -> ingredient != null).limit(64).toList();
            results = results == null ? List.of()
                    : results.stream().filter(stack -> stack != null && !stack.isEmpty())
                            .limit(16).map(ItemStack::copy).toList();
            durationTicks = Math.max(0, durationTicks);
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
            availableRecipes = availableRecipes == null ? List.of()
                    : availableRecipes.stream().filter(recipe -> recipe != null).limit(256).toList();
            details = details == null ? List.of()
                    : details.stream().filter(line -> line != null).limit(256).toList();
            progress = Math.max(0, progress);
            totalProgress = Math.max(0, totalProgress);
            if (activityState == null) activityState = ActivityState.UNKNOWN;
        }

        @Override
        public List<ItemStack> inputs() { return copy(inputs); }
        @Override
        public List<ItemStack> outputs() { return copy(outputs); }

        private static List<ItemStack> copy(List<ItemStack> stacks) {
            return stacks == null ? List.of()
                    : stacks.stream().filter(stack -> stack != null && !stack.isEmpty())
                            .limit(64).map(ItemStack::copy).toList();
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
