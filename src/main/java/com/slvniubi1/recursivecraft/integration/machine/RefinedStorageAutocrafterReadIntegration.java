package com.slvniubi1.recursivecraft.integration.machine;

import com.refinedmods.refinedstorage.api.autocrafting.Ingredient;
import com.refinedmods.refinedstorage.api.autocrafting.Pattern;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.autocrafting.ProcessingPatternState;
import com.refinedmods.refinedstorage.common.autocrafting.PatternState;
import com.refinedmods.refinedstorage.common.autocrafting.autocrafter.AutocrafterBlockEntity;
import com.refinedmods.refinedstorage.common.autocrafting.patterngrid.PatternType;
import com.refinedmods.refinedstorage.common.content.DataComponents;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only adapter for Refined Storage 2.x autocrafters. */
public final class RefinedStorageAutocrafterReadIntegration {
    private static final int MAX_PATTERNS = 9;
    private static volatile Field patternContainerField;
    private static volatile boolean boundarySelfTestLogged;
    private RefinedStorageAutocrafterReadIntegration() {}

    public static void register() {
        runBoundarySelfTestOnce();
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
        int skipped = 0;

        for (int slot = 0; slot < Math.min(patterns.getContainerSize(), MAX_PATTERNS); slot++) {
            ItemStack stack = patterns.getItem(slot);
            if (stack == null || stack.isEmpty()) continue;
            configured++;
            Pattern pattern = RefinedStorageApi.INSTANCE.getPattern(stack, level).orElse(null);
            if (pattern == null || pattern.layout() == null) {
                skipped++;
                continue;
            }

            List<MachineRecipeAdapterRegistry.Ingredient> ingredients = new ArrayList<>();
            boolean unsupportedIngredient = false;
            for (Ingredient ingredient : pattern.layout().ingredients()) {
                List<ItemStack> alternatives = ingredient.inputs().stream()
                        .filter(ItemResource.class::isInstance)
                        .map(ItemResource.class::cast)
                        .map(resource -> new ItemStack(resource.item()))
                        .filter(item -> !item.isEmpty())
                        .limit(64).toList();
                int ingredientCount = boundedPositiveCount(ingredient.amount());
                if (alternatives.isEmpty() || ingredientCount <= 0) {
                    // Never publish a partial recipe: omitting a fluid/tag/invalid input
                    // would make the planner claim that fewer materials are required.
                    unsupportedIngredient = true;
                    break;
                }
                ingredients.add(new MachineRecipeAdapterRegistry.Ingredient(
                        alternatives, ingredientCount));
            }
            if (unsupportedIngredient) {
                skipped++;
                continue;
            }

            List<ItemStack> outputs = new ArrayList<>();
            for (ResourceAmount output : pattern.layout().outputs()) {
                if (output.resource() instanceof ItemResource itemResource && output.amount() > 0) {
                    outputs.add(new ItemStack(itemResource.item(), boundedPositiveCount(output.amount())));
                }
            }
            if (outputs.isEmpty()) {
                skipped++;
                continue;
            }
            // Use the physical slot as a stable, path-safe identity. RS pattern IDs may
            // contain characters that are not valid in a Minecraft ResourceLocation path.
            ResourceLocation recipeId = ResourceLocation.fromNamespaceAndPath(
                    "refinedstorage", "autocrafter/pattern_" + slot);
            recipes.add(new MachineRecipeAdapterRegistry.Recipe(
                    recipeId, ingredients, outputs, 0));
            if (recipes.size() >= MAX_PATTERNS) break;
        }

        List<String> details = new ArrayList<>();
        details.add("配置样板：" + configured + " / " + Math.min(patterns.getContainerSize(), MAX_PATTERNS));
        details.add("已解析样板：" + recipes.size());
        details.add("跳过无效/无物品输出样板：" + skipped);
        details.add("运行状态：RS 未向只读适配器公开单机实时进度，显示为未知。");
        details.add("仅读取样板内容；不会移动样板、提交合成或修改网络。");
        return new MachineRecipeAdapterRegistry.MachineSnapshot(
                List.of(), List.of(), 0, 0, false, recipes, details,
                MachineRecipeAdapterRegistry.ActivityState.UNKNOWN);
    }

    /**
     * Headless integration check against the real autocrafter inventory populated
     * by RsPatternProbe. This invokes the same read-only inspection path as the HUD.
     */
    public static String selfTestRead(ServerLevel level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof AutocrafterBlockEntity)) {
            return "MISMATCH (autocrafter block entity missing)";
        }
        MachineRecipeAdapterRegistry.MachineSnapshot snapshot =
                inspect(null, level, pos, blockEntity);
        if (snapshot == null) return "MISMATCH (adapter returned null)";
        boolean found = snapshot.availableRecipes().stream().anyMatch(recipe ->
                recipe.results().stream().anyMatch(result ->
                        result.is(net.minecraft.world.item.Items.OAK_PLANKS)
                                && result.getCount() == 4)
                && recipe.ingredients().stream().anyMatch(ingredient ->
                        ingredient.count() == 1
                                && ingredient.alternatives().stream().anyMatch(
                                        stack -> stack.is(net.minecraft.world.item.Items.OAK_LOG))));
        boolean unknown = snapshot.activityState()
                == MachineRecipeAdapterRegistry.ActivityState.UNKNOWN;
        boolean ok = found && unknown && snapshot.availableRecipes().size() == 1;
        return (ok ? "OK" : "MISMATCH")
                + " recipes=" + snapshot.availableRecipes().size()
                + " foundOakLogToFourPlanks=" + found
                + " activityUnknown=" + unknown;
    }



    /** Inject an unencoded RS pattern temporarily and verify it is skipped safely. */
    public static String selfTestInvalidPattern(ServerLevel level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof AutocrafterBlockEntity autocrafter)) {
            return "MISMATCH (autocrafter block entity missing)";
        }
        Container patterns = readPatternContainer(autocrafter);
        if (patterns == null || patterns.getContainerSize() < 2) {
            return "MISMATCH (pattern container unavailable)";
        }
        ItemStack previous = patterns.getItem(1).copy();
        if (!previous.isEmpty()) return "MISMATCH (test slot 1 is occupied)";
        Item patternItem = BuiltInRegistries.ITEM.get(
                ResourceLocation.parse("refinedstorage:pattern"));
        if (patternItem == net.minecraft.world.item.Items.AIR) {
            return "MISMATCH (RS pattern item missing)";
        }
        try {
            // A pattern item without its encoded data component is intentionally invalid.
            patterns.setItem(1, new ItemStack(patternItem));
            MachineRecipeAdapterRegistry.MachineSnapshot snapshot =
                    inspect(null, level, pos, blockEntity);
            if (snapshot == null) return "MISMATCH (adapter returned null)";
            boolean validRecipePreserved = snapshot.availableRecipes().size() == 1
                    && snapshot.availableRecipes().stream().anyMatch(recipe ->
                            recipe.results().stream().anyMatch(result ->
                                    result.is(net.minecraft.world.item.Items.OAK_PLANKS)
                                            && result.getCount() == 4));
            boolean skippedInvalid = snapshot.details().stream()
                    .anyMatch(detail -> detail.equals("跳过无效/无物品输出样板：1"));
            boolean unknown = snapshot.activityState()
                    == MachineRecipeAdapterRegistry.ActivityState.UNKNOWN;
            boolean ok = validRecipePreserved && skippedInvalid && unknown;
            return (ok ? "OK" : "MISMATCH")
                    + " recipes=" + snapshot.availableRecipes().size()
                    + " skippedInvalid=" + skippedInvalid
                    + " validRecipePreserved=" + validRecipePreserved
                    + " activityUnknown=" + unknown;
        } finally {
            patterns.setItem(1, previous);
        }
    }

    /** Verify that a processing pattern with two outputs preserves both resources and amounts. */
    public static String selfTestMultiOutput(ServerLevel level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof AutocrafterBlockEntity autocrafter)) {
            return "MISMATCH (autocrafter block entity missing)";
        }
        Container patterns = readPatternContainer(autocrafter);
        if (patterns == null || patterns.getContainerSize() < 3) {
            return "MISMATCH (pattern container unavailable)";
        }
        ItemStack previous = patterns.getItem(2).copy();
        if (!previous.isEmpty()) return "MISMATCH (test slot 2 is occupied)";
        Item patternItem = BuiltInRegistries.ITEM.get(
                ResourceLocation.parse("refinedstorage:pattern"));
        if (patternItem == net.minecraft.world.item.Items.AIR) {
            return "MISMATCH (RS pattern item missing)";
        }
        try {
            ItemStack stack = new ItemStack(patternItem);
            stack.set(DataComponents.INSTANCE.getPatternState(),
                    new PatternState(UUID.randomUUID(), PatternType.PROCESSING));
            List<Optional<ProcessingPatternState.ProcessingIngredient>> ingredients = List.of(
                    Optional.of(new ProcessingPatternState.ProcessingIngredient(
                            new ResourceAmount(new ItemResource(net.minecraft.world.item.Items.OAK_LOG), 1),
                            List.of(ResourceLocation.parse("minecraft:logs")))),
                    Optional.of(new ProcessingPatternState.ProcessingIngredient(
                            new ResourceAmount(new ItemResource(net.minecraft.world.item.Items.IRON_INGOT), 2),
                            List.of())));
            List<Optional<ResourceAmount>> outputs = List.of(
                    Optional.of(new ResourceAmount(
                            new ItemResource(net.minecraft.world.item.Items.GOLD_INGOT), 70)),
                    Optional.of(new ResourceAmount(
                            new ItemResource(net.minecraft.world.item.Items.IRON_INGOT), 3)));
            stack.set(DataComponents.INSTANCE.getProcessingPatternState(),
                    new ProcessingPatternState(ingredients, outputs));
            patterns.setItem(2, stack);

            MachineRecipeAdapterRegistry.MachineSnapshot snapshot =
                    inspect(null, level, pos, blockEntity);
            if (snapshot == null) return "MISMATCH (adapter returned null)";
            MachineRecipeAdapterRegistry.Recipe recipe = snapshot.availableRecipes().stream()
                    .filter(candidate -> candidate.id().getPath().endsWith("pattern_2"))
                    .findFirst().orElse(null);
            boolean gold = recipe != null && recipe.results().stream().anyMatch(result ->
                    result.is(net.minecraft.world.item.Items.GOLD_INGOT) && result.getCount() == 64);
            boolean iron = recipe != null && recipe.results().stream().anyMatch(result ->
                    result.is(net.minecraft.world.item.Items.IRON_INGOT) && result.getCount() == 3);
            boolean alternativesPreserved = recipe != null && recipe.ingredients().stream().anyMatch(ingredient ->
                    ingredient.count() == 1
                            && ingredient.alternatives().stream().anyMatch(item ->
                                    item.is(net.minecraft.world.item.Items.OAK_LOG))
                            && ingredient.alternatives().stream().anyMatch(item ->
                                    item.is(net.minecraft.world.item.Items.BIRCH_LOG)));
            boolean separateIngredientPreserved = recipe != null && recipe.ingredients().stream().anyMatch(ingredient ->
                    ingredient.count() == 2 && ingredient.alternatives().size() == 1
                            && ingredient.alternatives().get(0).is(net.minecraft.world.item.Items.IRON_INGOT));
            // ResourceAmount rejects zero at construction time; verify the adapter's
            // shared boundary guard rejects zero without fabricating an ItemStack.
            boolean zeroAmountRejected = boundedPositiveCount(0L) == 0
                    && recipe != null && recipe.results().stream().noneMatch(result ->
                            result.is(net.minecraft.world.item.Items.DIAMOND));
            boolean unknown = snapshot.activityState()
                    == MachineRecipeAdapterRegistry.ActivityState.UNKNOWN;
            boolean ok = gold && iron && alternativesPreserved && separateIngredientPreserved
                    && zeroAmountRejected && unknown && snapshot.availableRecipes().size() == 2;
            return (ok ? "OK" : "MISMATCH")
                    + " recipes=" + snapshot.availableRecipes().size()
                    + " goldIngotClamped64=" + gold
                    + " ironIngot3=" + iron
                    + " oakOrBirchInput=" + alternativesPreserved
                    + " separateIronInput2=" + separateIngredientPreserved
                    + " zeroAmountRejected=" + zeroAmountRejected
                    + " activityUnknown=" + unknown;
        } finally {
            patterns.setItem(2, previous);
        }
    }

    /** Verify that a newly placed autocrafter with empty pattern slots reads as empty. */
    public static String selfTestEmpty(ServerLevel level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof AutocrafterBlockEntity)) {
            return "MISMATCH (autocrafter block entity missing)";
        }
        MachineRecipeAdapterRegistry.MachineSnapshot snapshot =
                inspect(null, level, pos, blockEntity);
        if (snapshot == null) return "MISMATCH (adapter returned null)";
        boolean empty = snapshot.availableRecipes().isEmpty();
        boolean unknown = snapshot.activityState()
                == MachineRecipeAdapterRegistry.ActivityState.UNKNOWN;
        return (empty && unknown ? "OK" : "MISMATCH")
                + " recipes=" + snapshot.availableRecipes().size()
                + " activityUnknown=" + unknown;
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

    /**
     * RS stores amounts as long; Minecraft ItemStack counts are bounded to 1..64.
     * A zero/negative amount is invalid and must be skipped, not silently turned into 1.
     */
    private static int boundedPositiveCount(long amount) {
        if (amount <= 0L) return 0;
        return (int) Math.min(64L, amount);
    }

    private static synchronized void runBoundarySelfTestOnce() {
        if (boundarySelfTestLogged) return;
        boundarySelfTestLogged = true;
        boolean ok = boundedPositiveCount(Long.MIN_VALUE) == 0
                && boundedPositiveCount(0L) == 0
                && boundedPositiveCount(1L) == 1
                && boundedPositiveCount(64L) == 64
                && boundedPositiveCount(65L) == 64
                && boundedPositiveCount(Long.MAX_VALUE) == 64;
        System.out.println("[RCC] RS autocrafter amount boundary selftest: "
                + (ok ? "OK" : "MISMATCH"));
    }
}
