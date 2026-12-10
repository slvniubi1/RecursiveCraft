package com.slvniubi1.recursivecraft.integration.machine;

import com.refinedmods.refinedstorage.api.autocrafting.Ingredient;
import com.refinedmods.refinedstorage.api.autocrafting.Pattern;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.autocrafting.autocrafter.AutocrafterBlockEntity;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Read-only adapter for Refined Storage 2.x autocrafters. */
public final class RefinedStorageAutocrafterReadIntegration {
    private static final int MAX_PATTERNS = 9;
    private static volatile Field patternContainerField;
    private RefinedStorageAutocrafterReadIntegration() {}

    public static void register() {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("refinedstorage:autocrafter"));
        if (block == Blocks.AIR) return;
        MachineRecipeAdapterRegistry.register(BuiltInRegistries.BLOCK.getKey(block),
                RefinedStorageAutocrafterReadIntegration::inspect);
    }

    private static MachineRecipeAdapterRegistry.MachineSnapshot inspect(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity) {
        if (!(blockEntity instanceof AutocrafterBlockEntity autocrafter)) return null;
        Container patterns = readPatternContainer(autocrafter);
        if (patterns == null) {
            return new MachineRecipeAdapterRegistry.MachineSnapshot(
                    List.of(), List.of(), 0, 0, false, List.of(),
                    List.of("RS 样板容器在当前版本不可读取；未尝试打开或修改机器界面。",
                            "运行状态：未知。"),
                    MachineRecipeAdapterRegistry.ActivityState.UNKNOWN);
        }
        List<MachineRecipeAdapterRegistry.Recipe> recipes = new ArrayList<>();
        int configured = 0;

        for (int slot = 0; slot < Math.min(patterns.getContainerSize(), MAX_PATTERNS); slot++) {
            ItemStack stack = patterns.getItem(slot);
            if (stack == null || stack.isEmpty()) continue;
            configured++;
            Pattern pattern = RefinedStorageApi.INSTANCE.getPattern(stack, level).orElse(null);
            if (pattern == null || pattern.layout() == null) continue;

            List<MachineRecipeAdapterRegistry.Ingredient> ingredients = new ArrayList<>();
            for (Ingredient ingredient : pattern.layout().ingredients()) {
                List<ItemStack> alternatives = ingredient.inputs().stream()
                        .filter(ItemResource.class::isInstance)
                        .map(ItemResource.class::cast)
                        .map(resource -> new ItemStack(resource.item()))
                        .filter(item -> !item.isEmpty())
                        .limit(64).toList();
                if (!alternatives.isEmpty()) {
                    ingredients.add(new MachineRecipeAdapterRegistry.Ingredient(
                            alternatives, boundedCount(ingredient.amount())));
                }
            }

            List<ItemStack> outputs = new ArrayList<>();
            for (ResourceAmount output : pattern.layout().outputs()) {
                if (output.resource() instanceof ItemResource itemResource && output.amount() > 0) {
                    outputs.add(new ItemStack(itemResource.item(), boundedCount(output.amount())));
                }
            }
            if (outputs.isEmpty()) continue;
            String recipePath = "autocrafter/" + pattern.id().toString().replace("-", "");
            ResourceLocation recipeId = ResourceLocation.fromNamespaceAndPath("refinedstorage", recipePath);
            recipes.add(new MachineRecipeAdapterRegistry.Recipe(
                    recipeId, ingredients, outputs, 0));
            if (recipes.size() >= MAX_PATTERNS) break;
        }

        List<String> details = new ArrayList<>();
        details.add("配置样板：" + configured + " / " + Math.min(patterns.getContainerSize(), MAX_PATTERNS));
        details.add("已解析样板：" + recipes.size());
        details.add("运行状态：RS 未向只读适配器公开单机实时进度，显示为未知。");
        details.add("仅读取样板内容；不会移动样板、提交合成或修改网络。");
        return new MachineRecipeAdapterRegistry.MachineSnapshot(
                List.of(), List.of(), 0, 0, false, recipes, details,
                MachineRecipeAdapterRegistry.ActivityState.UNKNOWN);
    }

    /**
     * RS 2.0.9 keeps the pattern inventory private and does not expose a public
     * getter. Read the field only; never call setters or create a menu.
     */
    private static Container readPatternContainer(AutocrafterBlockEntity autocrafter) {
        try {
            Field field = patternContainerField;
            if (field == null) {
                field = AutocrafterBlockEntity.class.getDeclaredField("patternContainer");
                field.setAccessible(true);
                patternContainerField = field;
            }
            Object value = field.get(autocrafter);
            return value instanceof Container container ? container : null;
        } catch (ReflectiveOperationException | RuntimeException error) {
            System.err.println("[RCC] unable to read RS autocrafter pattern inventory: "
                    + error.getClass().getSimpleName());
            return null;
        }
    }

    private static int boundedCount(long amount) {
        return (int) Math.max(1L, Math.min(64L, amount));
    }
}
