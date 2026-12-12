package com.slvniubi1.recursivecraft;

import com.slvniubi1.recursivecraft.command.CraftCommand;
import com.slvniubi1.recursivecraft.plan.CraftList;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.MaterialGuide;
import com.slvniubi1.recursivecraft.plan.RestockList;

import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@Mod(RecursiveCraft.MOD_ID)
public final class RecursiveCraft {

    public static final String MOD_ID = "recursivecraft";

    public RecursiveCraft(IEventBus modBus) {
        modBus.addListener(com.slvniubi1.recursivecraft.network.TreeNetworking::register);
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(this::onMachineTaskTick);
        NeoForge.EVENT_BUS.addListener(this::onServerStartedPersistence);
        NeoForge.EVENT_BUS.addListener(this::onBindWorkstationBySneakUse);
        com.slvniubi1.recursivecraft.integration.machine.VanillaMachineReadIntegration.register();
        com.slvniubi1.recursivecraft.integration.machine.VanillaRemoteGuiIntegration.register();
        registerOptionalMachineIntegrations();
        if (Boolean.getBoolean("recursivecraft.selftest")) {
            NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        }
    }


    /**
     * Register optional integrations only when their owning mod is present.
     * The bridge itself uses reflection and has no hard link to third-party classes.
     */
    private static void registerOptionalMachineIntegrations() {
        if (net.neoforged.fml.ModList.get().isLoaded("refinedstorage")) {
            try {
                Class<?> integration = Class.forName(
                        "com.slvniubi1.recursivecraft.integration.machine.RefinedStorageAutocrafterReadIntegration");
                integration.getMethod("register").invoke(null);
                System.out.println("[RCC] Refined Storage autocrafter read adapter registered");
                Class<?> furnaceExecution = Class.forName(
                        "com.slvniubi1.recursivecraft.integration.machine.VanillaMachineExecutionIntegration");
                furnaceExecution.getMethod("register").invoke(null);
            } catch (Throwable error) {
                System.err.println("[RCC] Refined Storage autocrafter read adapter unavailable: " + error);
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("irons_spellbooks")) {
            try {
                Class<?> integration = Class.forName(
                        "com.slvniubi1.recursivecraft.integration.machine.IronsSpellbooksCauldronIntegration");
                integration.getMethod("register").invoke(null);
                System.out.println("[RCC] Iron's Spells alchemist cauldron read adapter registered");
            } catch (Throwable error) {
                System.err.println("[RCC] Iron's Spells integration unavailable: " + error);
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
            try {
                com.slvniubi1.recursivecraft.integration.machine.MekanismRemoteGuiIntegration.register();
                System.out.println("[RCC] Mekanism remote GUI adapters registered");
            } catch (Throwable error) {
                System.err.println("[RCC] Mekanism remote GUI adapters unavailable: " + error);
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) {
            try {
                com.slvniubi1.recursivecraft.integration.machine.TaczGunSmithTableIntegration.register();
                System.out.println("[RCC] TACZ workstation remote GUI adapters registered");
            } catch (Throwable error) {
                System.err.println("[RCC] TACZ workstation remote GUI adapters unavailable: " + error);
            }
        }
        registerOptionalRecipeAdapters();
    }

    /** 模组配方 → 递归规划器的可选桥；每个适配器都是反射实现。 */
    private static void registerOptionalRecipeAdapters() {
        if (net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) {
            try {
                com.slvniubi1.recursivecraft.integration.recipe.FarmersDelightRecipeAdapter.register();
                System.out.println("[RCC] Farmer's Delight recipe adapter registered");
            } catch (Throwable error) {
                System.err.println("[RCC] Farmer's Delight recipe adapter unavailable: " + error);
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
            try {
                com.slvniubi1.recursivecraft.integration.recipe.MekanismRecipeAdapter.register();
                System.out.println("[RCC] Mekanism recipe adapter registered");
            } catch (Throwable error) {
                System.err.println("[RCC] Mekanism recipe adapter unavailable: " + error);
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) {
            try {
                com.slvniubi1.recursivecraft.integration.recipe.TaczRecipeAdapter.register();
                System.out.println("[RCC] TACZ recipe adapter registered");
            } catch (Throwable error) {
                System.err.println("[RCC] TACZ recipe adapter unavailable: " + error);
            }
        }
    }

    /** 验证机器配方快照的防御性复制、空值清理和数量上限。 */
    private static void machineRecipeSnapshotSelfTest() {
        var input = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3);
        var output = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 2);
        var ingredient = new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                .Ingredient(java.util.List.of(input), 64);
        var recipe = new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                .Recipe(ResourceLocation.parse("recursivecraft:selftest_machine"), java.util.List.of(ingredient),
                        java.util.List.of(output), 40);
        var snapshot = new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                .MachineSnapshot(java.util.List.of(input), java.util.List.of(output),
                        10, 40, true, java.util.List.of(recipe), java.util.List.of("机器详情"));

        input.setCount(1);
        output.setCount(1);
        snapshot.inputs().get(0).setCount(1);
        snapshot.outputs().get(0).setCount(1);
        recipe.results().get(0).setCount(1);
        var unknownState = new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                .MachineSnapshot(java.util.List.of(), java.util.List.of(), 0, 0, false,
                        java.util.List.of(), java.util.List.of(),
                        com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                                .ActivityState.UNKNOWN);
        boolean ok = snapshot.inputs().size() == 1
                && snapshot.inputs().get(0).getCount() == 3
                && snapshot.outputs().size() == 1
                && snapshot.outputs().get(0).getCount() == 2
                && snapshot.availableRecipes().size() == 1
                && snapshot.availableRecipes().get(0).results().get(0).getCount() == 2
                && snapshot.availableRecipes().get(0).ingredients().get(0).count() == 64
                && snapshot.details().equals(java.util.List.of("机器详情"))
                && unknownState.activityState()
                    == com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                            .ActivityState.UNKNOWN;
        boolean nullStackRejected = false;
        boolean oversizedStackListRejected = false;
        boolean nullRecipeRejected = false;
        boolean oversizedRecipeListRejected = false;
        boolean invalidIngredientCountRejected = false;
        boolean oversizedResultListRejected = false;
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .MachineSnapshot(java.util.Arrays.asList(input, null), java.util.List.of(),
                            0, 0, false, java.util.List.of());
        } catch (IllegalArgumentException expected) { nullStackRejected = true; }
        var tooManyStacks = new java.util.ArrayList<ItemStack>();
        for (int i = 0; i < 65; i++) tooManyStacks.add(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT));
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .MachineSnapshot(tooManyStacks, java.util.List.of(), 0, 0, false, java.util.List.of());
        } catch (IllegalArgumentException expected) { oversizedStackListRejected = true; }
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .Recipe(ResourceLocation.parse("recursivecraft:selftest_machine"), 
                            java.util.Arrays.asList(ingredient, null), java.util.List.of(output), 40);
        } catch (IllegalArgumentException expected) { nullRecipeRejected = true; }
        var tooManyRecipes = new java.util.ArrayList<
                com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry.Recipe>();
        for (int i = 0; i < 257; i++) tooManyRecipes.add(recipe);
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .MachineSnapshot(java.util.List.of(), java.util.List.of(), 0, 0, false, tooManyRecipes);
        } catch (IllegalArgumentException expected) { oversizedRecipeListRejected = true; }
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .Ingredient(java.util.List.of(input), Integer.MAX_VALUE);
        } catch (IllegalArgumentException expected) { invalidIngredientCountRejected = true; }
        var tooManyResults = new java.util.ArrayList<ItemStack>();
        for (int i = 0; i < 17; i++) tooManyResults.add(output);
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .Recipe(ResourceLocation.parse("recursivecraft:selftest_machine"),
                            java.util.List.of(ingredient), tooManyResults, 40);
        } catch (IllegalArgumentException expected) { oversizedResultListRejected = true; }
        ok &= nullStackRejected && oversizedStackListRejected && nullRecipeRejected
                && oversizedRecipeListRejected && invalidIngredientCountRejected && oversizedResultListRejected;
        System.out.println("[RCC] machine recipe snapshot selftest: " + (ok ? "OK" : "MISMATCH")
                + " nullStack=" + nullStackRejected + " oversizedStacks=" + oversizedStackListRejected
                + " nullRecipe=" + nullRecipeRejected + " oversizedRecipes=" + oversizedRecipeListRejected
                + " invalidIngredientCount=" + invalidIngredientCountRejected
                + " oversizedResults=" + oversizedResultListRejected);
    }


    /** 验证机器执行数据的边界拒绝、空栈过滤和防御性复制。 */
    private static void machineExecutionBoundarySelfTest(net.minecraft.server.MinecraftServer server) {
        var original = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 4);
        var validStacks = java.util.List.of(original, ItemStack.EMPTY);
        var request = new com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                .Request(ResourceLocation.parse("recursivecraft:selftest_execution"),
                        validStacks, validStacks);
        var result = new com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                .ExecutionResult(
                        com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry.Status.SUCCESS,
                        validStacks, "测试结果");
        original.setCount(1);
        request.expectedInputs().get(0).setCount(1);
        result.outputs().get(0).setCount(1);
        boolean ok = request.expectedInputs().size() == 1
                && request.expectedInputs().get(0).getCount() == 4
                && request.expectedOutputs().size() == 1
                && result.outputs().size() == 1
                && result.outputs().get(0).getCount() == 4
                && result.successful();

        var oversized = new java.util.ArrayList<ItemStack>();
        for (int i = 0; i < 65; i++) {
            oversized.add(new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT));
        }
        boolean oversizedRequestRejected = false;
        boolean oversizedResultRejected = false;
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                    .Request(ResourceLocation.parse("recursivecraft:selftest_execution"), oversized, oversized);
        } catch (IllegalArgumentException expected) {
            oversizedRequestRejected = true;
        }
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                    .ExecutionResult(
                            com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry.Status.SUCCESS,
                            oversized, "超限测试");
        } catch (IllegalArgumentException expected) {
            oversizedResultRejected = true;
        }
        boolean nullEntryRejected = false;
        try {
            new com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                    .Request(ResourceLocation.parse("recursivecraft:selftest_execution"),
                            java.util.Arrays.asList(original, null), java.util.List.of());
        } catch (IllegalArgumentException expected) {
            nullEntryRejected = true;
        }
        ok &= oversizedRequestRejected && oversizedResultRejected && nullEntryRejected;
        var step = new com.slvniubi1.recursivecraft.plan.RecipeStep(
                "recursivecraft:selftest_machine_recipe",
                new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 2),
                java.util.List.of(net.minecraft.world.item.crafting.Ingredient.of(
                        net.minecraft.world.item.Items.IRON_INGOT)),
                "测试机器",
                new com.slvniubi1.recursivecraft.plan.RecipeStep.MachineTarget(
                        "selftest", ResourceLocation.parse("minecraft:overworld"),
                        new net.minecraft.core.BlockPos(0, 64, 0),
                        ResourceLocation.parse("minecraft:furnace")));
        var planned = com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                .createRequest(step, java.util.List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)), 3);
        boolean planRequestOk = planned.recipeId().equals(ResourceLocation.parse(
                        "recursivecraft:selftest_machine_recipe"))
                && planned.expectedInputs().size() == 1
                && planned.expectedInputs().get(0).getCount() == 3
                && planned.expectedOutputs().size() == 1
                && planned.expectedOutputs().get(0).getCount() == 6;
        var plannedLine = new com.slvniubi1.recursivecraft.plan.CraftPlanner.Line(
                0, com.slvniubi1.recursivecraft.plan.CraftPlanner.Kind.CRAFT,
                net.minecraft.network.chat.Component.literal("测试机器工序"),
                new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT), 6, 0,
                "测试机器", 3, "recursivecraft:selftest_machine_recipe", java.util.List.of(),
                2, java.util.List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)),
                step.machineTarget());
        var lineRequest = com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                .createRequest(plannedLine);
        boolean lineRequestOk = lineRequest.expectedInputs().get(0).getCount() == 3
                && lineRequest.expectedOutputs().get(0).getCount() == 6;
        boolean invalidInputRejected = false;
        try {
            com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                    .createRequest(step, java.util.List.of(new ItemStack(net.minecraft.world.item.Items.DIAMOND)), 1);
        } catch (IllegalArgumentException expected) {
            invalidInputRejected = true;
        }
        boolean invalidCountRejected = false;
        try {
            com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry
                    .createRequest(step, java.util.List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)), 0);
        } catch (IllegalArgumentException expected) {
            invalidCountRejected = true;
        }
        boolean outputMatchingOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.outputMatchingSelfTest();
        boolean outputCopyIsolationOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.outputCopyIsolationSelfTest();
        boolean outputClaimOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.outputClaimSelfTest();
        boolean outputClaimExpiryOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.outputClaimExpirySelfTest();
        boolean machineLeaseOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.machineLeaseSelfTest();
        boolean dependencyGraphOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionDependencyGraph.selfTest();
        boolean dependencyGraphPersistenceOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.dependencyGraphPersistenceBoundarySelfTest();
        boolean worldSnapshotBoundaryOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.worldSnapshotBoundarySelfTest(server.registryAccess());
        boolean taskLifecycleOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTask.lifecycleSelfTest();
        boolean taskSnapshotRoundTripOk = taskLifecycleOk;
        boolean schedulerCapacityOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.schedulerCapacitySelfTest();
        boolean cancellationPropagationOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.cancellationPropagationSelfTest();
        ok &= planRequestOk && lineRequestOk && invalidInputRejected && invalidCountRejected
                && outputMatchingOk && outputCopyIsolationOk && outputClaimOk && outputClaimExpiryOk
                && machineLeaseOk && dependencyGraphOk && dependencyGraphPersistenceOk
                && worldSnapshotBoundaryOk && taskLifecycleOk && schedulerCapacityOk
                && cancellationPropagationOk;
        System.out.println("[RCC] machine execution boundary selftest: "
                + (ok ? "OK" : "MISMATCH") + " planRequest=" + planRequestOk + " lineRequest=" + lineRequestOk
                + " invalidInput=" + invalidInputRejected + " invalidCount=" + invalidCountRejected
                + " outputMatching=" + outputMatchingOk
                + " outputCopyIsolation=" + outputCopyIsolationOk
                + " outputClaim=" + outputClaimOk
                + " outputClaimExpiry=" + outputClaimExpiryOk
                + " machineLease=" + machineLeaseOk
                + " dependencyGraph=" + dependencyGraphOk
                + " dependencyGraphPersistenceBoundary=" + dependencyGraphPersistenceOk
                + " worldSnapshotBoundary=" + worldSnapshotBoundaryOk
                + " taskLifecycle=" + taskLifecycleOk
                + " taskSnapshotRoundTrip=" + taskSnapshotRoundTripOk
                + " schedulerCapacity=" + schedulerCapacityOk
                + " cancellationPropagation=" + cancellationPropagationOk
                + " oversizedRequest=" + oversizedRequestRejected + " oversizedResult=" + oversizedResultRejected
                + " nullEntry=" + nullEntryRejected);
    }

    private static void machineStatusPayloadSelfTest(net.minecraft.server.MinecraftServer server) {
        var lines = java.util.stream.IntStream.range(0, 32)
                .mapToObj(i -> "状态详情 " + i).toList();
        var payload = new com.slvniubi1.recursivecraft.network.MachineStatusPayload(
                "测试机器", "只读快照", lines);
        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), server.registryAccess());
        try {
            com.slvniubi1.recursivecraft.network.MachineStatusPayload.CODEC.encode(buf, payload);
            var decoded = com.slvniubi1.recursivecraft.network.MachineStatusPayload.CODEC.decode(buf);
            boolean roundtrip = decoded.machineName().equals("测试机器")
                    && decoded.heading().equals("只读快照")
                    && decoded.lines().size() == 32
                    && decoded.lines().get(31).equals("状态详情 31");
            var longText = new com.slvniubi1.recursivecraft.network.MachineStatusPayload(
                    "机".repeat(80), "标".repeat(300),
                    java.util.List.of("行".repeat(300)));
            boolean bounded = longText.machineName().codePointCount(0, longText.machineName().length()) == 64
                    && longText.heading().codePointCount(0, longText.heading().length()) == 256
                    && longText.lines().get(0).codePointCount(0, longText.lines().get(0).length()) == 256;
            System.out.println("[RCC] machine status payload selftest: "
                    + (roundtrip && bounded ? "OK" : "MISMATCH")
                    + " roundtrip=" + roundtrip + " bounded=" + bounded);
        } catch (Throwable error) {
            System.out.println("[RCC] machine status payload selftest failed: " + error);
            error.printStackTrace(System.out);
        } finally {
            buf.release();
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        CraftCommand.register(event.getDispatcher(), event.getBuildContext());
    }

    private void onMachineTaskTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        var server = event.getServer();
        var worldData = com.slvniubi1.recursivecraft.autocraft.MachineExecutionWorldData.get(server);
        worldData.restoreOnce(server);
        com.slvniubi1.recursivecraft.autocraft.MachineExecutionTaskManager.tick(server);
        worldData.capture(server);
    }

    private void onServerStartedPersistence(ServerStartedEvent event) {
        var server = event.getServer();
        com.slvniubi1.recursivecraft.autocraft.MachineExecutionWorldData.get(server).restoreOnce(server);
    }

    private void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            // World-level SavedData captures task and escrow state after server ticks.
            com.slvniubi1.recursivecraft.network.TreeService.clearBatchPreview(player);
            com.slvniubi1.recursivecraft.network.TreeService.clearMachinePlan(player);
        }
    }

    /**
     * 0.31 数据迁移：旧版本曾把潜行右键的模组机器误写进 RS 网络绑定表。
     * 仅检查已经加载且仍有方块实体的位置；不强制加载区块。
     */
    private void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;
        var server = player.getServer();
        if (server == null) return;
        // Machine tasks are restored once from the overworld SavedData root.
        for (var station : new java.util.ArrayList<>(
                com.slvniubi1.recursivecraft.plan.BoundWorkstationStore.get(player))) {
            var level = server.getLevel(net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION, station.dimension()));
            if (level == null || !level.hasChunkAt(station.pos())
                    || level.getBlockEntity(station.pos()) == null
                    || hasRsNetworkAt(level, station.pos())) continue;
            var blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getKey(level.getBlockState(station.pos()).getBlock());
            if (com.slvniubi1.recursivecraft.plan.BoundMachineStore.bind(
                    player, station.name(), station.dimension(), station.pos(), blockId)) {
                com.slvniubi1.recursivecraft.plan.BoundWorkstationStore.remove(player, station.name());
            }
        }
        com.slvniubi1.recursivecraft.network.TreeNetworking.sendMachineWorkstations(player);
    }

    private static boolean hasRsNetworkAt(net.minecraft.world.level.Level level,
                                          net.minecraft.core.BlockPos pos) {
        if (!net.neoforged.fml.ModList.get().isLoaded("refinedstorage")) return false;
        try {
            Class<?> bridge = Class.forName(
                    "com.slvniubi1.recursivecraft.integration.RefinedStorageStock");
            var method = bridge.getMethod("hasNetworkAt",
                    net.minecraft.world.level.Level.class, net.minecraft.core.BlockPos.class);
            return Boolean.TRUE.equals(method.invoke(null, level, pos));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 潜行右键方块即可绑定模组机器。
     * 机器位置写入 BoundMachineStore，绝不写入 RS 网络绑定表。
     */
    private void onBindWorkstationBySneakUse(
            net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide() || !event.getEntity().isCrouching()) return;
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return;

        var pos = event.getPos();
        var level = event.getLevel();
        var blockEntity = level.getBlockEntity(pos);
        var blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(pos).getBlock());

        // 允许工作台、铁砧等没有 BlockEntity 的工作站绑定。
        // 若玩家点到机器正前方的一格遮挡方块，且其背面紧邻唯一受支持的工作站，
        // 则将绑定目标解析到该工作站；不会扫描区块或跨越多格寻找目标。
        if (!supportsMachineBinding(blockId)) {
            var behindFace = pos.relative(event.getFace().getOpposite());
            if (level.hasChunkAt(behindFace)) {
                var behindId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                        .getKey(level.getBlockState(behindFace).getBlock());
                if (supportsMachineBinding(behindId)) {
                    pos = behindFace;
                    blockId = behindId;
                    blockEntity = level.getBlockEntity(pos);
                }
            }
        }
        if (blockEntity == null && !supportsMachineBinding(blockId)) return;

        var dimension = level.dimension().location();
        var machines = com.slvniubi1.recursivecraft.plan.BoundMachineStore.get(player);
        for (var machine : machines) {
            if (machine.dimension().equals(dimension) && machine.pos().equals(pos)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "这台机器已经绑定：" + machine.name()), true);
                return;
            }
        }
        if (machines.size() >= com.slvniubi1.recursivecraft.plan.BoundMachineStore.MAX_MACHINES) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "机器绑定数量已达上限（"
                            + com.slvniubi1.recursivecraft.plan.BoundMachineStore.MAX_MACHINES + "）"),
                    true);
            return;
        }

        String base = level.getBlockState(pos).getBlock().getName().getString().trim();
        if (base.isEmpty()) base = "工作站";
        if (base.length() > 19) base = base.substring(0, 19).trim();
        String name = base;
        int suffix = 2;
        while (containsMachineName(machines, name)) {
            String tail = " " + suffix++;
            int limit = Math.max(1, 24 - tail.length());
            name = base.substring(0, Math.min(base.length(), limit)) + tail;
        }

        blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(pos).getBlock());
        boolean bound = com.slvniubi1.recursivecraft.plan.BoundMachineStore.bind(
                player, name, dimension, pos, blockId);
        if (bound) {
            com.slvniubi1.recursivecraft.network.TreeNetworking.sendMachineWorkstations(player);
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "已绑定模组机器：" + name), true);
        }
    }

    /** 可绑定：有只读配方适配器，或有专用远程 GUI 适配器（工作台等无 BlockEntity 的方块）。 */
    private static boolean supportsMachineBinding(net.minecraft.resources.ResourceLocation blockId) {
        return com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                .supports(blockId)
                || com.slvniubi1.recursivecraft.integration.machine.MachineAdapterRegistry
                .hasRemoteGui(blockId);
    }

    private static boolean containsMachineName(
            java.util.List<com.slvniubi1.recursivecraft.plan.BoundMachineStore.Machine> machines,
            String name) {
        for (var machine : machines) {
            if (machine.name().equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    /** 仅用于无头环境自检：-Drecursivecraft.selftest=true */
    private void onServerStarted(ServerStartedEvent event) {
        // Mod constructors run before every third-party block registry entry is guaranteed
        // to exist. Retry optional block integrations after registries are frozen so the
        // autocrafter adapter cannot silently skip registration while resolving Blocks.
        if (net.neoforged.fml.ModList.get().isLoaded("refinedstorage")) {
            try {
                com.slvniubi1.recursivecraft.integration.machine.RefinedStorageAutocrafterReadIntegration.register();
            } catch (Throwable error) {
                System.err.println("[RCC] Refined Storage autocrafter adapter registration failed: " + error);
            }
        }
        var level = event.getServer().overworld();
        boolean itemSupportOk = com.slvniubi1.recursivecraft.integration.PatternlessItemSupport.selfTest();
        System.out.println("[RCC] patternless item component selftest: "
                + (itemSupportOk ? "OK" : "MISMATCH"));
        boolean ingredientMatchingOk = com.slvniubi1.recursivecraft.integration.PatternlessItemSupport
                .ingredientMatchingSelfTest();
        System.out.println("[RCC] patternless ingredient matching selftest: "
                + (ingredientMatchingOk ? "OK" : "MISMATCH"));
        boolean workstationMatchingOk = com.slvniubi1.recursivecraft.integration.PatternlessCrafting
                .ingredientMatchingSelfTest();
        System.out.println("[RCC] patternless workstation ingredient matching selftest: "
                + (workstationMatchingOk ? "OK" : "MISMATCH"));
        boolean arithmeticOk = CraftPlanner.arithmeticSelfTest();
        System.out.println("[RCC] planner arithmetic selftest: " + (arithmeticOk ? "OK" : "MISMATCH"));
        boolean cycleOk = CraftPlanner.cycleDetectionSelfTest();
        System.out.println("[RCC] planner cycle selftest: " + (cycleOk ? "OK" : "MISMATCH"));
        boolean displayStackOk = CraftPlanner.displayStackSelfTest();
        System.out.println("[RCC] craft tree display stack selftest: "
                + (displayStackOk ? "OK" : "MISMATCH"));
        boolean renderDedupOk = CraftPlanner.renderInputDedupSelfTest();
        System.out.println("[RCC] planner render input dedup selftest: "
                + (renderDedupOk ? "OK" : "MISMATCH"));
        boolean externalRecipeOk = com.slvniubi1.recursivecraft.plan.ExternalRecipeRegistry.selfTest();
        System.out.println("[RCC] external recipe registry selftest: "
                + (externalRecipeOk ? "OK" : "MISMATCH"));
        boolean taczResultIdOk = com.slvniubi1.recursivecraft.integration.recipe
                .TaczRecipeAdapter.selfTest();
        System.out.println("[RCC] TACZ result id selftest: "
                + (taczResultIdOk ? "OK" : "MISMATCH"));
        machineRecipeSnapshotSelfTest();
        boolean furnacePreflightOk = com.slvniubi1.recursivecraft.integration.machine
                .VanillaFurnacePreflight.selfTest();
        System.out.println("[RCC] vanilla furnace preflight selftest: "
                + (furnacePreflightOk ? "OK" : "MISMATCH"));
        boolean materialTransactionOk = com.slvniubi1.recursivecraft.integration.machine
                .MachineMaterialTransaction.selfTest();
        System.out.println("[RCC] machine material transaction selftest: "
                + (materialTransactionOk ? "OK" : "MISMATCH"));
        boolean machineReadAdaptersOk = java.util.List.of(
                "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
                "minecraft:brewing_stand", "minecraft:stonecutter", "minecraft:crafting_table",
                "minecraft:anvil", "minecraft:chipped_anvil", "minecraft:damaged_anvil").stream()
                .map(ResourceLocation::parse)
                .allMatch(com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry::supports);
        boolean rsReadAdapterOk = !net.neoforged.fml.ModList.get().isLoaded("refinedstorage")
                || com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                        .supports(ResourceLocation.parse("refinedstorage:autocrafter"));
        boolean remoteGuiAdaptersOk = java.util.List.of(
                "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
                "minecraft:brewing_stand", "minecraft:crafting_table", "minecraft:stonecutter",
                "minecraft:smithing_table", "minecraft:anvil", "minecraft:grindstone",
                "minecraft:loom", "minecraft:cartography_table").stream()
                .map(ResourceLocation::parse)
                .allMatch(com.slvniubi1.recursivecraft.integration.machine.MachineAdapterRegistry::hasRemoteGui);
        System.out.println("[RCC] vanilla machine read adapter selftest: "
                + (machineReadAdaptersOk ? "OK" : "MISMATCH"));
        System.out.println("[RCC] RS autocrafter read adapter selftest: "
                + (rsReadAdapterOk ? "OK" : "MISMATCH"));
        boolean mekanismRemoteGuiOk = !net.neoforged.fml.ModList.get().isLoaded("mekanism")
                || java.util.List.of(
                        "mekanism:energized_smelter", "mekanism:enrichment_chamber",
                        "mekanism:crusher", "mekanism:osmium_compressor", "mekanism:combiner",
                        "mekanism:purification_chamber", "mekanism:chemical_injection_chamber",
                        "mekanism:metallurgic_infuser", "mekanism:formulaic_assemblicator").stream()
                .map(ResourceLocation::parse)
                .allMatch(com.slvniubi1.recursivecraft.integration.machine.MachineAdapterRegistry::hasRemoteGui);
        System.out.println("[RCC] vanilla remote GUI adapter selftest: "
                + (remoteGuiAdaptersOk ? "OK" : "MISMATCH"));
        boolean taczRemoteGuiOk = !net.neoforged.fml.ModList.get().isLoaded("tacz")
                || java.util.List.of("tacz:gun_smith_table", "tacz:workbench_a",
                        "tacz:workbench_b", "tacz:workbench_c").stream()
                .map(ResourceLocation::parse)
                .allMatch(com.slvniubi1.recursivecraft.integration.machine.MachineAdapterRegistry::hasRemoteGui);
        System.out.println("[RCC] Mekanism remote GUI adapter selftest: "
                + (mekanismRemoteGuiOk ? "OK" : "MISMATCH"));
        System.out.println("[RCC] TACZ workstation remote GUI adapter selftest: "
                + (taczRemoteGuiOk ? "OK" : "MISMATCH"));

        boolean dependencyGraphSnapshotOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionDependencyGraph.selfTest();
        System.out.println("[RCC] dependency graph snapshot selftest: "
                + (dependencyGraphSnapshotOk ? "OK" : "MISMATCH"));
        machineExecutionBoundarySelfTest(event.getServer());
        boolean outputClaimCleanupOk = com.slvniubi1.recursivecraft.autocraft
                .MachineExecutionTaskManager.outputClaimCleanupSelfTest();
        System.out.println("[RCC] machine output claim cleanup selftest: "
                + (outputClaimCleanupOk ? "OK" : "MISMATCH"));
        String[] samples = {
                "minecraft:crafting_table",
                "minecraft:diamond_pickaxe",
                "minecraft:piston",
                "minecraft:hopper",
                "minecraft:iron_ingot",
                "minecraft:glass",
                "minecraft:stone_stairs",
                "minecraft:netherite_pickaxe",
                "minecraft:redstone"
        };
        for (String sample : samples) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(sample));
            if (item == null || item == net.minecraft.world.item.Items.AIR) {
                System.out.println("[RCC] skip unknown item " + sample);
                continue;
            }
            CraftPlanner.Plan plan = new CraftPlanner(level, null).run(new ItemStack(item), 1);
            System.out.println("[RCC] ===== " + sample + " =====");
            for (CraftPlanner.Line line : plan.lines) {
                System.out.println("[RCC] " + "| ".repeat(line.depth()) + line.text().getString());
            }
            System.out.println("[RCC] base materials: " + plan.baseNeeded.size());
            plan.baseNeeded.forEach((k, v) ->
                    System.out.println("[RCC]   -> " + BuiltInRegistries.ITEM.getKey(k) + " x" + v));
            System.out.println("[RCC] stations: " + plan.stationUses
                    + (plan.stationFuel.isEmpty() ? "" : " fuel=" + plan.stationFuel));
        }
        refinedStorageSelfTest(level);
        boolean rsMachineSourceOk = com.slvniubi1.recursivecraft.integration
                .RefinedStorageMachineMaterialSource.selfTest();
        System.out.println("[RCC] RS machine material source selftest: "
                + (rsMachineSourceOk ? "OK" : "MISMATCH"));
        boolean furnaceInputDestinationOk = com.slvniubi1.recursivecraft.integration.machine
                .VanillaFurnaceInputDestination.selfTest();
        System.out.println("[RCC] vanilla furnace input destination selftest: "
                + (furnaceInputDestinationOk ? "OK" : "MISMATCH"));
        boolean materialInputPlanOk = com.slvniubi1.recursivecraft.integration.machine
                .MachineExecutionAdapterRegistry.materialInputPlanSelfTest();
        System.out.println("[RCC] machine material input plan selftest: "
                + (materialInputPlanOk ? "OK" : "MISMATCH"));
        treePayloadSelfTest(event.getServer());
        processViewSelfTest(event.getServer());
        patternAuditSelfTest(event.getServer());
        patternPlanSelfTest(event.getServer());
        recipeChoiceSelfTest(event.getServer());
        tasksSelfTest(event.getServer());
        plansToListSelfTest(event.getServer());
        batchPreviewSelfTest(event.getServer());
        orderAuditSelfTest(event.getServer());
        restockSelfTest(event.getServer());
        materialGuideSelfTest();
        materialLocatorSelfTest(event.getServer());
        patternMatchSelfTest(event.getServer());
        craftBatchSelfTest(event.getServer());
        autocraftPayloadSelfTest(event.getServer());
        listSelfTest(event.getServer());
        recipeSelfTest(event.getServer());
        compareSelfTest(event.getServer());

        // 命令层自检：控制台没有玩家，验证解析与降级路径不抛异常
        try {
            var server = event.getServer();
            var console = server.createCommandSourceStack();
            server.getCommands().performPrefixedCommand(console, "rccraft minecraft:hopper");
            server.getCommands().performPrefixedCommand(console, "rccraft minecraft:hopper 1 all");
            server.getCommands().performPrefixedCommand(console, "rccraft stock");
            server.getCommands().performPrefixedCommand(console, "rccraft tree minecraft:hopper");
            server.getCommands().performPrefixedCommand(console, "rccraft auto minecraft:hopper");
            server.getCommands().performPrefixedCommand(console, "rccraft tasks");
            server.getCommands().performPrefixedCommand(console, "rccraft cancel");
            System.out.println("[RCC] command selftest ok");
        } catch (Throwable t) {
            System.out.println("[RCC] command selftest failed: " + t);
        }
        System.out.println("[RCC] selftest done");
    }

    /**
     * 合成树网络包的编解码往返自检。
     *
     * <p>无头环境没有客户端，无法真的弹界面；这里验证「服务端构造 → 编码 → 解码」
     * 字段完全一致，保证客户端拿到的是同一棵树。</p>
     */
    private static void treePayloadSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            ItemStack target = new ItemStack(item);
            CraftPlanner.Plan plan = new CraftPlanner(server.overworld(), null).run(target, 3);

            // 0.13：树快照携带库存来源。用两张合成快照验证聚合字段与来源明细。
            com.slvniubi1.recursivecraft.stock.ExternalStock stock =
                    com.slvniubi1.recursivecraft.stock.MergedStock.of(java.util.List.of(
                            com.slvniubi1.recursivecraft.stock.ExternalStock.of(
                                    "RS 网格", java.util.Map.of(item, 64L)),
                            com.slvniubi1.recursivecraft.stock.ExternalStock.of(
                                    "RS 网络 #1", java.util.Map.of(
                                            net.minecraft.world.item.Items.GOLD_INGOT, 32L))),
                            "RS 网格 + 1 网络");

            com.slvniubi1.recursivecraft.network.CraftTreePayload payload =
                    com.slvniubi1.recursivecraft.network.CraftTreePayload.from(plan, target, 3,
                            java.util.Set.of(item), stock);

            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, payload);
                var decoded = com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);

                boolean ok = decoded.entries().size() == payload.entries().size()
                        && decoded.bases().size() == payload.bases().size()
                        && decoded.stations().size() == payload.stations().size()
                        && decoded.count() == 3
                        && decoded.target().getItem() == item
                        && decoded.stockLabel().equals(payload.stockLabel())
                        && decoded.craftSteps() == payload.craftSteps()
                        && decoded.patternedSteps() == payload.patternedSteps()
                        && decoded.targets().size() == 1
                        && !decoded.list()
                        && decoded.entries().stream().anyMatch(e ->
                                e.pattern() == com.slvniubi1.recursivecraft.network.CraftTreePayload.PATTERN_READY)
                        && decoded.entries().stream().allMatch(e -> e.kind() != com.slvniubi1.recursivecraft.plan.CraftPlanner.Kind.CRAFT.ordinal()
                                || e.pattern() >= 0)
                        && decoded.stockSources().size() == 2
                        && decoded.aggregated()
                        && decoded.stockSources().get(0).total() == 64
                        && decoded.stockSources().get(1).label().equals("RS 网络 #1");

                System.out.println("[RCC] tree payload roundtrip: " + (ok ? "OK" : "MISMATCH")
                        + " entries=" + decoded.entries().size()
                        + " bases=" + decoded.bases().size()
                        + " stations=" + decoded.stations().size()
                        + " patterns=" + decoded.patternedSteps() + "/" + decoded.craftSteps()
                        + " sources=" + decoded.stockSources().size()
                        + " fuel=" + decoded.stations().stream()
                                .filter(s -> !s.fuel().isEmpty()).count()
                        + " bytes=" + buf.readableBytes());
            } finally {
                buf.release();
            }
        } catch (Throwable t) {
            System.out.println("[RCC] tree payload selftest failed: " + t);
        }
    }

    /**
     * 0.14 工序视图自检：从真实合成树压出步骤清单，验证顺序是合法拓扑序、
     * 分组没有丢步骤、文本版可用。
     */
    private static void processViewSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            ItemStack target = new ItemStack(item);
            CraftPlanner.Plan plan = new CraftPlanner(server.overworld(), null).run(target, 3);
            var payload = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    plan, target, 3, java.util.Set.of(item));
            var view = com.slvniubi1.recursivecraft.network.ProcessView.of(payload);

            boolean countOk = !view.ordered().isEmpty()
                    && view.ordered().size() == payload.craftSteps();
            boolean numbered = true;
            boolean topoOk = true;
            java.util.Map<net.minecraft.world.item.Item, Integer> position = new java.util.HashMap<>();
            for (int i = 0; i < view.ordered().size(); i++) {
                var step = view.ordered().get(i);
                if (step.no() != i + 1) numbered = false;
                position.put(step.stack().getItem(), i);
            }
            for (int i = 0; i < view.ordered().size(); i++) {
                var step = view.ordered().get(i);
                for (net.minecraft.world.item.ItemStack input : step.inputs()) {
                    Integer at = position.get(input.getItem());
                    if (at != null && at >= i) topoOk = false;
                }
            }

            int groupedSteps = 0;
            long groupedCrafts = 0;
            boolean stationsOk = true;
            for (var group : view.groups()) {
                groupedSteps += group.steps().size();
                groupedCrafts += group.crafts();
                for (var step : group.steps()) {
                    if (!step.station().equals(group.station())) stationsOk = false;
                }
            }
            boolean groupsOk = groupedSteps == view.ordered().size()
                    && groupedCrafts == view.totalCrafts() && stationsOk;
            String text = com.slvniubi1.recursivecraft.network.ProcessView.toText(payload, view);
            boolean textOk = text.startsWith("[工序视图]")
                    && text.contains("还需准备")
                    && text.contains("次操作");
            var empty = com.slvniubi1.recursivecraft.network.ProcessView.of(
                    com.slvniubi1.recursivecraft.network.CraftTreePayload.emptyList());
            boolean emptyOk = empty.ordered().isEmpty() && empty.groups().isEmpty();

            boolean ok = countOk && numbered && topoOk && groupsOk && textOk && emptyOk;
            System.out.println("[RCC] process view selftest: " + (ok ? "OK" : "MISMATCH")
                    + " steps=" + view.ordered().size()
                    + " groups=" + view.groups().size()
                    + " crafts=" + view.totalCrafts()
                    + " numbered=" + numbered + " topo=" + topoOk
                    + " groupsOk=" + groupsOk + " text=" + textOk + " empty=" + emptyOk);
        } catch (Throwable t) {
            System.out.println("[RCC] process view selftest failed: " + t);
        }
    }

    /**
     * 0.15 样板体检自检：缺样板步骤、影响范围、样板建议与新字段的编解码往返。
     */
    private static void patternAuditSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            ItemStack target = new ItemStack(item);
            CraftPlanner.Plan plan = new CraftPlanner(server.overworld(), null).run(target, 3);

            // 部分覆盖：只给铁锭样板，其余合成步骤应全部算作缺样板
            var partial = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    plan, target, 3, java.util.Set.of(net.minecraft.world.item.Items.IRON_INGOT));
            var result = com.slvniubi1.recursivecraft.network.PatternAudit.of(partial);
            boolean partition = result.total() == partial.craftSteps()
                    && result.ready() + result.missingCount() + result.unknown() == result.total()
                    && result.ready() > 0 && result.missingCount() > 0
                    && result.auditable();
            boolean detailOk = true;
            for (var missing : result.missing()) {
                if (missing.ingredients().isEmpty() || missing.perCraft() <= 0
                        || missing.dependents() < 0 || missing.station().isEmpty()) {
                    detailOk = false;
                }
            }

            var allMissing = com.slvniubi1.recursivecraft.network.PatternAudit.of(
                    com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                            plan, target, 3, java.util.Set.of()));
            boolean allMissingOk = allMissing.total() > 0
                    && allMissing.missingCount() == allMissing.total()
                    && allMissing.ready() == 0 && allMissing.auditable();

            var unknown = com.slvniubi1.recursivecraft.network.PatternAudit.of(
                    com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                            plan, target, 3, (java.util.Set<Item>) null));
            boolean unknownOk = unknown.total() > 0
                    && unknown.unknown() == unknown.total()
                    && !unknown.auditable() && unknown.missing().isEmpty();

            String text = com.slvniubi1.recursivecraft.network.PatternAudit.toText(partial, result);
            boolean textOk = text.startsWith("[样板体检]") && text.contains("样板建议")
                    && text.contains("缺样板");

            // 新字段往返：每个合成节点的 perCraft 与原料槽位都不能丢
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            boolean roundtrip;
            try {
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, partial);
                var decoded = com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);
                roundtrip = decoded.entries().size() == partial.entries().size();
                for (int i = 0; i < partial.entries().size() && roundtrip; i++) {
                    var a = partial.entries().get(i);
                    var b = decoded.entries().get(i);
                    if (a.perCraft() != b.perCraft()
                            || a.ingredients().size() != b.ingredients().size()) {
                        roundtrip = false;
                    }
                }
            } finally {
                buf.release();
            }

            boolean ok = partition && detailOk && allMissingOk && unknownOk && textOk && roundtrip;
            System.out.println("[RCC] pattern audit selftest: " + (ok ? "OK" : "MISMATCH")
                    + " total=" + result.total() + " ready=" + result.ready()
                    + " missing=" + result.missingCount() + " unknown=" + result.unknown()
                    + " partition=" + partition + " detail=" + detailOk
                    + " allMissing=" + allMissingOk + " unknownCase=" + unknownOk
                    + " text=" + textOk + " roundtrip=" + roundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] pattern audit selftest failed: " + t);
        }
    }

    /**
     * 0.16 样板方案库自检：JSON 往返、坏数据拒绝、存档列表与两个网络包往返。
     */
    private static void patternPlanSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            ItemStack target = new ItemStack(item, 3);
            var plan = new CraftPlanner(server.overworld(), null).run(target, 3);
            var payload = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    plan, target, 3, java.util.Set.of());
            var audit = com.slvniubi1.recursivecraft.network.PatternAudit.of(payload);
            var patternPlan = com.slvniubi1.recursivecraft.network.PatternPlan.fromAudit(
                    payload, audit, "活塞样板");

            String json = com.slvniubi1.recursivecraft.network.PatternPlan.toJson(patternPlan);
            var decoded = com.slvniubi1.recursivecraft.network.PatternPlan.fromJson(json);
            boolean roundtrip = decoded.name().equals("活塞样板")
                    && decoded.target().equals("minecraft:piston")
                    && decoded.targetCount() == 3
                    && decoded.suggestions().size() == patternPlan.suggestions().size();
            boolean inputsOk = true;
            for (var suggestion : decoded.suggestions()) {
                if (suggestion.inputs().isEmpty() || suggestion.outputCount() <= 0) inputsOk = false;
            }

            boolean rejectsBad = false;
            try {
                com.slvniubi1.recursivecraft.network.PatternPlan.fromJson("{}");
            } catch (IllegalArgumentException e) {
                rejectsBad = true;
            }
            boolean rejectsMod = false;
            try {
                com.slvniubi1.recursivecraft.network.PatternPlan.fromJson(
                        json.replace("\"mod\":\"recursivecraft\"", "\"mod\":\"other\""));
            } catch (IllegalArgumentException e) {
                rejectsMod = true;
            }
            boolean rejectsItem = false;
            try {
                com.slvniubi1.recursivecraft.network.PatternPlan.fromJson(
                        json.replace("minecraft:piston", "minecraft:no_such_item"));
            } catch (IllegalArgumentException e) {
                rejectsItem = true;
            }

            var second = new com.slvniubi1.recursivecraft.network.PatternPlan.Plan(
                    "空方案", System.currentTimeMillis(), "minecraft:stick", 1, false,
                    java.util.List.of());
            String listJson = com.slvniubi1.recursivecraft.network.PatternPlan.toJsonList(
                    java.util.List.of(patternPlan, second));
            boolean listOk = com.slvniubi1.recursivecraft.network.PatternPlan.fromJsonList(listJson)
                    .size() == 2;

            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            boolean payloadOk;
            try {
                var action = com.slvniubi1.recursivecraft.network.PatternPlanActionPayload.save(patternPlan);
                com.slvniubi1.recursivecraft.network.PatternPlanActionPayload.CODEC.encode(buf, action);
                var decodedAction =
                        com.slvniubi1.recursivecraft.network.PatternPlanActionPayload.CODEC.decode(buf);
                payloadOk = decodedAction.action()
                        == com.slvniubi1.recursivecraft.network.PatternPlanActionPayload.Action.SAVE
                        && decodedAction.json().equals(json);

                var listPayload = com.slvniubi1.recursivecraft.network.PatternPlanListPayload.of(
                        java.util.List.of(patternPlan, second));
                com.slvniubi1.recursivecraft.network.PatternPlanListPayload.CODEC.encode(buf, listPayload);
                var decodedList =
                        com.slvniubi1.recursivecraft.network.PatternPlanListPayload.CODEC.decode(buf);
                payloadOk = payloadOk && decodedList.plans().size() == 2
                        && decodedList.plans().get(0).equals(json);
            } finally {
                buf.release();
            }

            boolean ok = roundtrip && inputsOk && rejectsBad && rejectsMod && rejectsItem
                    && listOk && payloadOk;
            System.out.println("[RCC] pattern plan selftest: " + (ok ? "OK" : "MISMATCH")
                    + " suggestions=" + decoded.suggestions().size()
                    + " roundtrip=" + roundtrip + " inputs=" + inputsOk
                    + " rejects=" + (rejectsBad && rejectsMod && rejectsItem)
                    + " list=" + listOk + " payload=" + payloadOk);
        } catch (Throwable t) {
            System.out.println("[RCC] pattern plan selftest failed: " + t);
        }
    }

    /**
     * 0.17 配方选择持久化自检：合并语义（覆盖 / 删除 / 新增）与树快照回带。
     */
    private static void recipeChoiceSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item piston = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            Item iron = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:iron_ingot"));
            Item stick = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:stick"));

            java.util.Map<Item, String> saved = new java.util.LinkedHashMap<>();
            saved.put(piston, "minecraft:old_recipe");
            saved.put(iron, "minecraft:keep_recipe");
            var requests = java.util.List.of(
                    new com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.Choice(
                            new ItemStack(piston), "minecraft:new_recipe"),
                    new com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.Choice(
                            new ItemStack(iron), ""),
                    new com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.Choice(
                            new ItemStack(stick), "minecraft:third_recipe"));
            boolean changed = com.slvniubi1.recursivecraft.network.TreeService.mergeChoices(
                    saved, requests);
            boolean mergeOk = changed
                    && "minecraft:new_recipe".equals(saved.get(piston))
                    && !saved.containsKey(iron)
                    && "minecraft:third_recipe".equals(saved.get(stick));
            boolean noChange = !com.slvniubi1.recursivecraft.network.TreeService.mergeChoices(
                    saved, requests);

            ItemStack target = new ItemStack(piston, 3);
            var plan = new CraftPlanner(server.overworld(), null).run(target, 3);
            var choices = java.util.List.of(new com.slvniubi1.recursivecraft.network
                    .CraftTreePayload.Choice(new ItemStack(stick), "minecraft:third_recipe"));
            var payload = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    plan, target, 3, java.util.Set.of(), null, choices);

            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, payload);
                var decoded = com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);
                roundtrip = decoded.choices().size() == 1
                        && decoded.choices().get(0).item().getItem() == stick
                        && decoded.choices().get(0).recipeId().equals("minecraft:third_recipe");
            } finally {
                buf.release();
            }

            boolean nullStore = com.slvniubi1.recursivecraft.plan.RecipeChoiceStore.get(null)
                    .isEmpty();
            boolean ok = mergeOk && noChange && roundtrip && nullStore;
            System.out.println("[RCC] recipe choice selftest: " + (ok ? "OK" : "MISMATCH")
                    + " merge=" + mergeOk + " idempotent=" + noChange
                    + " payload=" + roundtrip + " emptyStore=" + nullStore);
        } catch (Throwable t) {
            System.out.println("[RCC] recipe choice selftest failed: " + t);
        }
    }

    /**
     * 0.18 任务面板自检：任务列表与操作包的编解码往返。
     */
    private static void tasksSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var entries = java.util.List.of(
                    new com.slvniubi1.recursivecraft.network.TasksPayload.TaskEntry(
                            "Oak Planks", 64, "READY", 0),
                    new com.slvniubi1.recursivecraft.network.TasksPayload.TaskEntry(
                            "Iron Ingot", 12, "RUNNING", 37));
            var payload = new com.slvniubi1.recursivecraft.network.TasksPayload(entries);
            var refresh = com.slvniubi1.recursivecraft.network.TaskActionPayload.refresh();
            var cancel = com.slvniubi1.recursivecraft.network.TaskActionPayload.cancelAll();

            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.TasksPayload.CODEC.encode(buf, payload);
                var decoded =
                        com.slvniubi1.recursivecraft.network.TasksPayload.CODEC.decode(buf);
                roundtrip = decoded.tasks().size() == 2
                        && decoded.tasks().get(0).label().equals("Oak Planks")
                        && decoded.tasks().get(0).amount() == 64
                        && decoded.tasks().get(1).percent() == 37
                        && decoded.tasks().get(1).state().equals("RUNNING");

                com.slvniubi1.recursivecraft.network.TaskActionPayload.CODEC.encode(buf, refresh);
                var decodedRefresh =
                        com.slvniubi1.recursivecraft.network.TaskActionPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedRefresh.action()
                        == com.slvniubi1.recursivecraft.network.TaskActionPayload.Action.REFRESH;

                com.slvniubi1.recursivecraft.network.TaskActionPayload.CODEC.encode(buf, cancel);
                var decodedCancel =
                        com.slvniubi1.recursivecraft.network.TaskActionPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedCancel.action()
                        == com.slvniubi1.recursivecraft.network.TaskActionPayload.Action.CANCEL_ALL;
            } finally {
                buf.release();
            }

            System.out.println("[RCC] tasks selftest: " + (roundtrip ? "OK" : "MISMATCH")
                    + " entries=" + entries.size() + " actions=2");
        } catch (Throwable t) {
            System.out.println("[RCC] tasks selftest failed: " + t);
        }
    }

    /**
     * 0.19 方案合并自检：清单累加语义与批量请求包往返。
     */
    private static void plansToListSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item iron = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:iron_ingot"));
            Item stick = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:stick"));
            java.util.List<ItemStack> list = new java.util.ArrayList<>();
            int first = CraftList.merge(list, new ItemStack(iron), 10);
            int second = CraftList.merge(list, new ItemStack(iron), 5);
            int third = CraftList.merge(list, new ItemStack(stick), 3);
            boolean merged = first == 1 && second == 0 && third == 1
                    && list.size() == 2 && list.get(0).getCount() == 15
                    && list.get(1).getCount() == 3;
            // 覆盖语义仍在：手动在树里改数量不会变成累加
            boolean overwrite = CraftList.put(list, new ItemStack(iron), 20)
                    == CraftList.PutResult.UPDATED && list.get(0).getCount() == 20;

            var payload = com.slvniubi1.recursivecraft.network.PlansToListPayload.of(
                    java.util.List.of("活塞样板", "铁镐样板"), true);
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.PlansToListPayload.CODEC.encode(buf, payload);
                var decoded =
                        com.slvniubi1.recursivecraft.network.PlansToListPayload.CODEC.decode(buf);
                roundtrip = decoded.submit() && decoded.names().size() == 2
                        && decoded.names().get(0).equals("活塞样板")
                        && decoded.names().get(1).equals("铁镐样板");
            } finally {
                buf.release();
            }

            boolean ok = merged && overwrite && roundtrip;
            System.out.println("[RCC] plans to list selftest: " + (ok ? "OK" : "MISMATCH")
                    + " merged=" + merged + " overwrite=" + overwrite + " payload=" + roundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] plans to list selftest failed: " + t);
        }
    }

    /**
     * 0.20 批量预演自检：请求与结果包往返、汇总统计。
     */
    private static void batchPreviewSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var entries = java.util.List.of(
                    new com.slvniubi1.recursivecraft.network.BatchPreviewPayload.PreviewEntry(
                            "Oak Planks", 64, "SUCCESS", 128, List.of(), 2, ""),
                    new com.slvniubi1.recursivecraft.network.BatchPreviewPayload.PreviewEntry(
                            "Diamond Pickaxe", 1, "NO_PATTERN", -1, List.of(), 0, ""),
                    new com.slvniubi1.recursivecraft.network.BatchPreviewPayload.PreviewEntry(
                            "Iron Ingot", 8, "MISSING", -1,
                            List.of(new com.slvniubi1.recursivecraft.network.BatchPreviewPayload
                                    .Missing("Raw Iron", 8)), 1, ""));
            var payload = new com.slvniubi1.recursivecraft.network.BatchPreviewPayload(
                    true, entries, 1234L);
            boolean summary = payload.readyCount() == 1 && payload.noPatternCount() == 1
                    && payload.missingCount() == 1 && payload.problemCount() == 2;

            var request = com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.of(
                    new ItemStack(net.minecraft.world.item.Items.STICK), 7);
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.BatchPreviewPayload.CODEC.encode(buf, payload);
                var decoded =
                        com.slvniubi1.recursivecraft.network.BatchPreviewPayload.CODEC.decode(buf);
                roundtrip = decoded.list() && decoded.createdAt() == 1234L
                        && decoded.entries().size() == 3
                        && decoded.entries().get(0).maxAmount() == 128
                        && decoded.entries().get(2).missing().get(0).amount() == 8;

                com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.CODEC.encode(buf, request);
                var decodedRequest =
                        com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.CODEC.decode(buf);
                roundtrip = roundtrip && !decodedRequest.list()
                        && decodedRequest.target().getItem() == net.minecraft.world.item.Items.STICK
                        && decodedRequest.count() == 7;

                var listRequest = com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.ofList();
                com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.CODEC.encode(buf, listRequest);
                var decodedList =
                        com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedList.list() && decodedList.target().isEmpty();
            } finally {
                buf.release();
            }

            boolean ok = summary && roundtrip;
            System.out.println("[RCC] batch preview selftest: " + (ok ? "OK" : "MISMATCH")
                    + " summary=" + summary + " payload=" + roundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] batch preview selftest failed: " + t);
        }
    }

    /**
     * 0.21 整单精算自检：基础材料总需求 / 净缺口拆分与结果包往返。
     */
    private static void orderAuditSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item iron = net.minecraft.world.item.Items.IRON_INGOT;
            Item raw = net.minecraft.world.item.Items.RAW_IRON;
            // 外部库存 5 个粗铁：10 个铁锭的总需求是 10，净缺口应该是 5
            var plan = new CraftPlanner(server.overworld(), null, java.util.Map.of(raw, 5L))
                    .run(new ItemStack(iron), 10);
            long need = plan.baseDemand.getOrDefault(raw, 0L);
            long shortfall = plan.baseNeeded.getOrDefault(raw, 0L);
            boolean split = need == 10 && shortfall == 5 && need - shortfall == 5;

            var materials = List.of(new com.slvniubi1.recursivecraft.network.OrderAuditPayload
                    .MaterialEntry(new ItemStack(raw), 10, 5, 5,
                    com.slvniubi1.recursivecraft.network.CraftTreePayload.PATTERN_NONE,
                    "挖矿掉落粗铁，可直接烧炼成锭"));
            var gaps = List.of(new ItemStack(iron));
            var payload = new com.slvniubi1.recursivecraft.network.OrderAuditPayload(
                    true, 3, "背包 + RS", materials, gaps, 10, 5, 5, 2, 1, true, true);
            boolean summary = payload.shortfallKinds() == 1
                    && payload.missingPatternKinds() == 1 && !payload.fullyFeasible();

            var request = com.slvniubi1.recursivecraft.network.RequestOrderAuditPayload.ofList();
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.OrderAuditPayload.CODEC.encode(buf, payload);
                var decoded =
                        com.slvniubi1.recursivecraft.network.OrderAuditPayload.CODEC.decode(buf);
                roundtrip = decoded.list() && decoded.targetCount() == 3
                        && decoded.materials().size() == 1
                        && decoded.materials().get(0).need() == 10
                        && decoded.materials().get(0).shortfall() == 5
                        && decoded.patternGaps().size() == 1
                        && decoded.stockAvailable() && decoded.patternKnown();

                com.slvniubi1.recursivecraft.network.RequestOrderAuditPayload.CODEC.encode(buf, request);
                var decodedRequest =
                        com.slvniubi1.recursivecraft.network.RequestOrderAuditPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedRequest.list() && decodedRequest.target().isEmpty();
            } finally {
                buf.release();
            }

            boolean ok = split && summary && roundtrip;
            System.out.println("[RCC] order audit selftest: " + (ok ? "OK" : "MISMATCH")
                    + " need=" + need + " shortfall=" + shortfall
                    + " split=" + split + " summary=" + summary + " payload=" + roundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] order audit selftest failed: " + t);
        }
    }

    /**
     * 0.22 补料清单自检：合并、勾选、清理与两个包往返。
     */
    private static void restockSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item iron = net.minecraft.world.item.Items.IRON_INGOT;
            Item stick = net.minecraft.world.item.Items.STICK;
            List<RestockList.Entry> entries = new java.util.ArrayList<>();
            boolean first = RestockList.add(entries, new ItemStack(iron), 10);
            boolean merged = RestockList.add(entries, new ItemStack(iron), 5);
            boolean second = RestockList.add(entries, new ItemStack(stick), 3);
            boolean mergeOk = first && merged && second && entries.size() == 2
                    && entries.get(0).needed() == 10 && entries.get(1).needed() == 3;

            boolean toggled = RestockList.toggle(entries, 0)
                    && entries.get(0).done() && RestockList.doneCount(entries) == 1;
            // 重新加入同一物品要清掉勾选（需求又变了，得重新去补）
            boolean reAdded = RestockList.add(entries, new ItemStack(iron), 7)
                    && !entries.get(0).done() && entries.get(0).needed() == 10;
            int cleared = RestockList.clearDone(entries);
            boolean clearOk = cleared == 0 && entries.size() == 2;
            RestockList.toggle(entries, 0);
            cleared = RestockList.clearDone(entries);
            clearOk = clearOk && cleared == 1 && entries.size() == 1;

            var action = com.slvniubi1.recursivecraft.network.RestockActionPayload.addMissing(
                    List.of(new ItemStack(iron), new ItemStack(stick)), List.of(10, 3));
            var list = com.slvniubi1.recursivecraft.network.RestockListPayload.of(
                    List.of(RestockList.Entry.of(new ItemStack(iron), 10),
                            RestockList.Entry.of(new ItemStack(stick), 3).withDone(true)));
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.RestockActionPayload.CODEC.encode(buf, action);
                var decodedAction =
                        com.slvniubi1.recursivecraft.network.RestockActionPayload.CODEC.decode(buf);
                roundtrip = decodedAction.action()
                        == com.slvniubi1.recursivecraft.network.RestockActionPayload.Action.ADD_MISSING
                        && decodedAction.stacks().size() == 2
                        && decodedAction.counts().get(0) == 10;

                com.slvniubi1.recursivecraft.network.RestockListPayload.CODEC.encode(buf, list);
                var decodedList =
                        com.slvniubi1.recursivecraft.network.RestockListPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedList.entries().size() == 2
                        && decodedList.entries().get(0).needed() == 10
                        && decodedList.entries().get(1).done();
            } finally {
                buf.release();
            }

            boolean emptyStore = com.slvniubi1.recursivecraft.plan.RestockStore.get(null).isEmpty();
            boolean ok = mergeOk && toggled && reAdded && clearOk && roundtrip && emptyStore;
            System.out.println("[RCC] restock selftest: " + (ok ? "OK" : "MISMATCH")
                    + " merge=" + mergeOk + " toggle=" + toggled
                    + " reAdd=" + reAdded + " clear=" + clearOk
                    + " payload=" + roundtrip + " emptyStore=" + emptyStore);
        } catch (Throwable t) {
            System.out.println("[RCC] restock selftest failed: " + t);
        }
    }

    /** 0.24 配方 / 样板一致性自检：原料比较（忽略顺序）与结果包往返。 */
    private static void patternMatchSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item raw = net.minecraft.world.item.Items.RAW_IRON;
            Item stick = net.minecraft.world.item.Items.STICK;
            boolean same = com.slvniubi1.recursivecraft.network.TreeService.sameInputs(
                    List.of(new ItemStack(raw), new ItemStack(stick)),
                    List.of(new ItemStack(stick), new ItemStack(raw)));
            boolean different = !com.slvniubi1.recursivecraft.network.TreeService.sameInputs(
                    List.of(new ItemStack(raw), new ItemStack(stick)),
                    List.of(new ItemStack(raw), new ItemStack(raw)));

            var mismatch = new com.slvniubi1.recursivecraft.network.PatternMatchPayload.Mismatch(
                    new ItemStack(net.minecraft.world.item.Items.IRON_PICKAXE), 3,
                    List.of(new ItemStack(raw), new ItemStack(stick)),
                    List.of(new ItemStack(stick), new ItemStack(stick)));
            var payload = new com.slvniubi1.recursivecraft.network.PatternMatchPayload(
                    false, 5, true, 1, 1, List.of(mismatch));
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.PatternMatchPayload.CODEC.encode(buf, payload);
                var decoded =
                        com.slvniubi1.recursivecraft.network.PatternMatchPayload.CODEC.decode(buf);
                roundtrip = !decoded.list() && decoded.checked() == 5
                        && decoded.networkFound() && decoded.mismatches().size() == 1
                        && decoded.mismatches().get(0).planned().size() == 2
                        && decoded.mismatches().get(0).patterned().size() == 2;

                var request = com.slvniubi1.recursivecraft.network.RequestPatternMatchPayload.ofList();
                com.slvniubi1.recursivecraft.network.RequestPatternMatchPayload.CODEC.encode(buf, request);
                var decodedRequest =
                        com.slvniubi1.recursivecraft.network.RequestPatternMatchPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedRequest.list() && decodedRequest.target().isEmpty();
            } finally {
                buf.release();
            }

            boolean ok = same && different && roundtrip;
            System.out.println("[RCC] pattern match selftest: " + (ok ? "OK" : "MISMATCH")
                    + " orderInsensitive=" + same + " detectsDiff=" + different
                    + " payload=" + roundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] pattern match selftest failed: " + t);
        }
    }

    /**
     * 0.28 批次库自检：名字校验、同名覆盖、上限、灌回清单的纯逻辑，以及操作包与
     * 列表包（含整份物品与数量）的编解码往返。
     */
    private static void craftBatchSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var batches = new java.util.ArrayList<com.slvniubi1.recursivecraft.plan.CraftBatches.Batch>();
            List<ItemStack> items = List.of(
                    new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 32),
                    new ItemStack(net.minecraft.world.item.Items.REDSTONE, 16));

            boolean nameOk = com.slvniubi1.recursivecraft.plan.CraftBatches.normalizeName("  主基地  自动化 ").equals("主基地 自动化")
                    && com.slvniubi1.recursivecraft.plan.CraftBatches.normalizeName("   ") == null;
            var added = com.slvniubi1.recursivecraft.plan.CraftBatches.put(batches,
                    new com.slvniubi1.recursivecraft.plan.CraftBatches.Batch("甲", items));
            var updated = com.slvniubi1.recursivecraft.plan.CraftBatches.put(batches,
                    new com.slvniubi1.recursivecraft.plan.CraftBatches.Batch("甲", List.of()));
            boolean putOk = added == com.slvniubi1.recursivecraft.plan.CraftBatches.PutResult.ADDED
                    && updated == com.slvniubi1.recursivecraft.plan.CraftBatches.PutResult.UPDATED
                    && batches.size() == 1 && batches.get(0).items().isEmpty();

            // 上限：塞满后再加应为 FULL
            for (int i = 1; i < com.slvniubi1.recursivecraft.plan.CraftBatches.MAX_BATCHES; i++) {
                com.slvniubi1.recursivecraft.plan.CraftBatches.put(batches,
                        new com.slvniubi1.recursivecraft.plan.CraftBatches.Batch("批" + i, items));
            }
            var overflow = com.slvniubi1.recursivecraft.plan.CraftBatches.put(batches,
                    new com.slvniubi1.recursivecraft.plan.CraftBatches.Batch("超", items));
            boolean capOk = overflow == com.slvniubi1.recursivecraft.plan.CraftBatches.PutResult.FULL
                    && batches.size() == com.slvniubi1.recursivecraft.plan.CraftBatches.MAX_BATCHES;
            boolean removed = com.slvniubi1.recursivecraft.plan.CraftBatches.remove(batches, "批1")
                    && com.slvniubi1.recursivecraft.plan.CraftBatches.find(batches, "批1") == null;

            var action = com.slvniubi1.recursivecraft.network.CraftBatchActionPayload.load("甲");
            var list = com.slvniubi1.recursivecraft.network.CraftBatchListPayload.of(List.of(
                    new com.slvniubi1.recursivecraft.plan.CraftBatches.Batch("主基地", items)));
            boolean roundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftBatchActionPayload.CODEC.encode(buf, action);
                var decodedAction =
                        com.slvniubi1.recursivecraft.network.CraftBatchActionPayload.CODEC.decode(buf);
                roundtrip = decodedAction.action()
                        == com.slvniubi1.recursivecraft.network.CraftBatchActionPayload.Action.LOAD
                        && decodedAction.name().equals("甲");

                com.slvniubi1.recursivecraft.network.CraftBatchListPayload.CODEC.encode(buf, list);
                var decodedList =
                        com.slvniubi1.recursivecraft.network.CraftBatchListPayload.CODEC.decode(buf);
                roundtrip = roundtrip && decodedList.batches().size() == 1
                        && decodedList.batches().get(0).name().equals("主基地")
                        && decodedList.batches().get(0).items().size() == 2
                        && decodedList.batches().get(0).items().get(0).getCount() == 32;

                // 0.29：批次 JSON 导出 / 导入往返，外加导入包的编解码
                String batchJson = com.slvniubi1.recursivecraft.plan.CraftBatchJson.toJson(list.batches());
                var parsedBatches = com.slvniubi1.recursivecraft.plan.CraftBatchJson.fromJson(batchJson);
                boolean jsonOk = parsedBatches.size() == 1
                        && parsedBatches.get(0).name().equals("主基地")
                        && parsedBatches.get(0).items().size() == 2
                        && parsedBatches.get(0).items().get(0).getCount() == 32;
                var importPayload = new com.slvniubi1.recursivecraft.network.CraftBatchImportPayload(parsedBatches);
                var importBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                        io.netty.buffer.Unpooled.buffer(), server.registryAccess());
                try {
                    com.slvniubi1.recursivecraft.network.CraftBatchImportPayload.CODEC.encode(importBuf, importPayload);
                    var decodedImport = com.slvniubi1.recursivecraft.network.CraftBatchImportPayload.CODEC.decode(importBuf);
                    jsonOk = jsonOk && decodedImport.batches().size() == 1
                            && decodedImport.batches().get(0).items().size() == 2;
                } finally {
                    importBuf.release();
                }
                roundtrip = roundtrip && jsonOk;
                System.out.println("[RCC] craft batch json selftest: " + (jsonOk ? "OK" : "MISMATCH"));
            } finally {
                buf.release();
            }

            boolean emptyStore = com.slvniubi1.recursivecraft.plan.CraftBatchStore.get(null).isEmpty();
            boolean ok = nameOk && putOk && capOk && removed && roundtrip && emptyStore;
            System.out.println("[RCC] craft batch selftest: " + (ok ? "OK" : "MISMATCH")
                    + " name=" + nameOk + " put=" + putOk + " cap=" + capOk
                    + " remove=" + removed + " payload=" + roundtrip + " emptyStore=" + emptyStore);
        } catch (Throwable t) {
            System.out.println("[RCC] craft batch selftest failed: " + t);
        }
    }

    /**
     * 0.27 材料定位自检：从活塞树里定位铁锭，确认能找出用到它的步骤、注册名、
     * 来源提示与 JEI / REI 查询词；再确认一个树里根本不存在的物品返回空结果。
     */
    private static void materialLocatorSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            Item piston = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:piston"));
            ItemStack target = new ItemStack(piston);
            CraftPlanner.Plan plan = new CraftPlanner(server.overworld(), null).run(target, 3);
            var tree = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    plan, target, 3, java.util.Set.of());

            var iron = com.slvniubi1.recursivecraft.network.MaterialLocator.of(
                    tree, net.minecraft.world.item.Items.IRON_INGOT);
            boolean usesOk = iron.hasUses() && iron.uses().stream().allMatch(
                    u -> u.inputCount() > 0 && !u.product().isEmpty());
            boolean idOk = iron.itemId().equals("minecraft:iron_ingot")
                    && !iron.hint().isEmpty();
            boolean queryOk = com.slvniubi1.recursivecraft.network.MaterialLocator.viewerQuery(
                    net.minecraft.world.item.Items.IRON_INGOT).equals("@minecraft:iron_ingot");
            var absent = com.slvniubi1.recursivecraft.network.MaterialLocator.of(
                    tree, net.minecraft.world.item.Items.DIAMOND_BLOCK);
            boolean absentOk = !absent.hasUses() && !absent.producedInTree();

            boolean ok = usesOk && idOk && queryOk && absentOk;
            System.out.println("[RCC] material locator selftest: " + (ok ? "OK" : "MISMATCH")
                    + " uses=" + iron.uses().size() + " id=" + iron.itemId()
                    + " produced=" + iron.producedInTree()
                    + " query=" + com.slvniubi1.recursivecraft.network.MaterialLocator.viewerQuery(
                            net.minecraft.world.item.Items.IRON_INGOT)
                    + " absent=" + absentOk);
        } catch (Throwable t) {
            System.out.println("[RCC] material locator selftest failed: " + t);
        }
    }

    /** 0.23 材料来源提示自检：命名启发式要给出方向，认不出时要标明推测。 */
    private static void materialGuideSelfTest() {
        try {
            String raw = MaterialGuide.text(net.minecraft.world.item.Items.RAW_IRON);
            String ore = MaterialGuide.text(net.minecraft.world.item.Items.IRON_ORE);
            String log = MaterialGuide.text(net.minecraft.world.item.Items.OAK_LOG);
            String stick = MaterialGuide.text(net.minecraft.world.item.Items.STICK);
            boolean ok = raw.contains("粗矿") && ore.contains("挖")
                    && log.contains("砍") && stick.contains("推测");
            System.out.println("[RCC] material guide selftest: " + (ok ? "OK" : "MISMATCH")
                    + " raw=" + raw + " ore=" + ore + " log=" + log + " stick=" + stick);
        } catch (Throwable t) {
            System.out.println("[RCC] material guide selftest failed: " + t);
        }
    }

    /**
     * 0.8 新增的两个包（提交请求 / 结果回执）的编解码往返。
     *
     * <p>无头环境没有客户端，至少保证服务端写出的字段能被原样读回。</p>
     */
    private static void autocraftPayloadSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            ItemStack target = new ItemStack(BuiltInRegistries.ITEM.get(
                    ResourceLocation.parse("minecraft:iron_ingot")));
            var request = new com.slvniubi1.recursivecraft.network.RequestAutocraftPayload(target, 64);
            var reply = com.slvniubi1.recursivecraft.network.AutocraftReplyPayload.of(
                    com.slvniubi1.recursivecraft.network.AutocraftReplyPayload.Kind.SUCCESS,
                    "已提交：铁锭 × 64");

            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.RequestAutocraftPayload.CODEC.encode(buf, request);
                var decodedRequest =
                        com.slvniubi1.recursivecraft.network.RequestAutocraftPayload.CODEC.decode(buf);

                com.slvniubi1.recursivecraft.network.AutocraftReplyPayload.CODEC.encode(buf, reply);
                var decodedReply =
                        com.slvniubi1.recursivecraft.network.AutocraftReplyPayload.CODEC.decode(buf);

                boolean ok = decodedRequest.count() == 64
                        && decodedRequest.target().getItem() == target.getItem()
                        && decodedReply.kind() == reply.kind()
                        && decodedReply.message().equals(reply.message());

                System.out.println("[RCC] autocraft payload roundtrip: " + (ok ? "OK" : "MISMATCH")
                        + " count=" + decodedRequest.count()
                        + " kind=" + decodedReply.kind()
                        + " bytes=" + buf.readableBytes());
            } finally {
                buf.release();
            }
        } catch (Throwable t) {
            System.out.println("[RCC] autocraft payload selftest failed: " + t);
        }
    }

    /**
     * 0.11 换配方自检。
     *
     * <p>用石台阶做样本：它同时有工作台配方和多种切石机配方，候选一定多于一条。
     * 断言三件事：</p>
     * <ol>
     *   <li>默认规划能列出候选，并标出当前用的是第几条；</li>
     *   <li>强制指定另一条时，树的根节点真的换成了那条配方；</li>
     *   <li>请求包/树快照能把配方 id 与候选列表无损带过网络；坏 id 静默回退。</li>
     * </ol>
     */
    private static void recipeSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var level = server.overworld();
            Item stairs = BuiltInRegistries.ITEM.get(
                    ResourceLocation.parse("minecraft:stone_stairs"));
            ItemStack target = new ItemStack(stairs);

            CraftPlanner.Plan basePlan = new CraftPlanner(level, null).run(target, 4);
            CraftPlanner.Line base = stairsLine(basePlan, stairs);
            boolean listed = base != null && base.switchable()
                    && base.recipeOptions().size() > 1
                    && base.text().getString().contains("配方");

            String altId = "";
            if (base != null) {
                for (var option : base.recipeOptions()) {
                    if (!option.id().equals(base.recipeId())) {
                        altId = option.id();
                        break;
                    }
                }
            }

            CraftPlanner.Plan switchedPlan = new CraftPlanner(level, null)
                    .forceRecipe(stairs, altId)
                    .run(target, 4);
            CraftPlanner.Line switched = stairsLine(switchedPlan, stairs);
            boolean switchedOk = !altId.isEmpty() && switched != null
                    && switched.recipeId().equals(altId)
                    && switched.recipeOptions().size() == base.recipeOptions().size()
                    // 不只是元数据变了：工作站/次数必须跟着新配方重算
                    && (!switched.station().equals(base.station())
                        || switched.crafts() != base.crafts());

            // 坏 id：不应该抛异常，也不该把节点变成「不可合成」
            CraftPlanner.Plan fallbackPlan = new CraftPlanner(level, null)
                    .forceRecipe(stairs, "minecraft:definitely_not_a_recipe")
                    .run(target, 4);
            CraftPlanner.Line fallback = stairsLine(fallbackPlan, stairs);
            boolean fallbackOk = fallback != null && !fallback.recipeId().isEmpty()
                    && !fallback.recipeId().equals("minecraft:definitely_not_a_recipe");

            // 树快照往返：配方 id 与候选列表逐项一致
            var payload = com.slvniubi1.recursivecraft.network.CraftTreePayload.from(
                    switchedPlan, target, 4, null);
            boolean payloadOk = false;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, payload);
                var decoded = com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);
                var entry = decoded.entries().stream()
                        .filter(e -> e.stack().getItem() == stairs && e.switchable())
                        .findFirst().orElse(null);
                payloadOk = entry != null && entry.recipeId().equals(altId)
                        && entry.recipes().stream().allMatch(o -> !o.label().getString().isBlank())
                        && entry.recipes().size() == payload.entries().stream()
                                .filter(e -> e.stack().getItem() == stairs && e.switchable())
                                .findFirst().map(e -> e.recipes().size()).orElse(-1);
            } finally {
                buf.release();
            }

            // 请求包往返：清单模式 + 手动配方选择 + 聚合开关（0.13）
            var request = new com.slvniubi1.recursivecraft.network.RequestCraftTreePayload(
                    ItemStack.EMPTY, 0, true, true, java.util.List.of(
                    new com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.Choice(
                            new ItemStack(stairs), altId)));
            boolean requestOk;
            net.minecraft.network.RegistryFriendlyByteBuf reqBuf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.CODEC.encode(reqBuf, request);
                var decodedReq =
                        com.slvniubi1.recursivecraft.network.RequestCraftTreePayload.CODEC.decode(reqBuf);
                requestOk = decodedReq.list() && decodedReq.aggregate()
                        && decodedReq.choices().size() == 1
                        && decodedReq.choices().get(0).item().getItem() == stairs
                        && decodedReq.choices().get(0).recipeId().equals(altId);
            } finally {
                reqBuf.release();
            }

            boolean ok = listed && switchedOk && fallbackOk && payloadOk && requestOk;
            System.out.println("[RCC] recipe switch selftest: " + (ok ? "OK" : "MISMATCH")
                    + " options=" + (base == null ? -1 : base.recipeOptions().size())
                    + " recipe=" + (base == null ? "?" : base.station() + "->"
                            + (switched == null ? "?" : switched.station()))
                    + " switched=" + switchedOk + " fallback=" + fallbackOk
                    + " payload=" + payloadOk + " request=" + requestOk);
        } catch (Throwable t) {
            System.out.println("[RCC] recipe switch selftest failed: " + t);
            t.printStackTrace(System.out);
        }
    }

    /**
     * 0.12 配方对比自检。
     *
     * <p>用石台阶（工作台 6 石→4 台阶 / 切石机 1 石→1 台阶）验证：</p>
     * <ol>
     *   <li>默认规划的那条排在第一位并标「当前」；</li>
     *   <li>每条方案的「共 N 件」等于基础材料求和，且不同方案的件数确实不同；</li>
     *   <li>「最省」唯一，且件数就是所有方案里的最小值；</li>
     *   <li>指定另一条配方时它会被排到第一列；</li>
     *   <li>对比请求/结果两个包能无损过网络。</li>
     * </ol>
     */
    private static void compareSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var level = server.overworld();
            Item stairs = BuiltInRegistries.ITEM.get(
                    ResourceLocation.parse("minecraft:stone_stairs"));

            var planner = new CraftPlanner(level, null, null, true);
            var result = com.slvniubi1.recursivecraft.plan.RecipeComparison.compare(
                    planner, stairs, 4, "", null);

            boolean listed = result.options().size() >= 2
                    && result.options().size() <= com.slvniubi1.recursivecraft.plan
                            .RecipeComparison.MAX_OPTIONS;
            boolean currentOk = result.options().stream()
                    .anyMatch(o -> o.id().equals(result.currentId()) && o.current());

            boolean sumOk = true;
            boolean noManual = true;
            long min = Long.MAX_VALUE;
            long max = Long.MIN_VALUE;
            for (var option : result.options()) {
                long sum = 0;
                for (var base : option.bases()) sum += base.amount();
                if (sum != option.baseUnits() || sum <= 0) sumOk = false;
                if (option.manualSteps() != -1) noManual = false;
                min = Math.min(min, option.baseUnits());
                max = Math.max(max, option.baseUnits());
            }
            boolean different = min != max;
            final long floor = min;
            boolean bestOk = result.options().stream()
                    .filter(com.slvniubi1.recursivecraft.plan.RecipeComparison.Option::best)
                    .count() == 1
                    && result.options().stream()
                    .filter(com.slvniubi1.recursivecraft.plan.RecipeComparison.Option::best)
                    .allMatch(o -> o.baseUnits() == floor);

            // 指定对比里最后一条为「当前」：它必须被排到第一列
            String lastId = result.options().isEmpty() ? ""
                    : result.options().get(result.options().size() - 1).id();
            var pinned = com.slvniubi1.recursivecraft.plan.RecipeComparison.compare(
                    planner, stairs, 4, lastId, null);
            boolean pinnedOk = !lastId.isEmpty() && !pinned.options().isEmpty()
                    && pinned.options().get(0).current()
                    && pinned.options().get(0).id().equals(lastId);

            // 同一 planner 经历默认方案 -> 指定方案 -> 再次默认方案后，
            // 结果必须与第一次完全一致；覆盖 reset() 对需求、产出、循环与配方状态的隔离。
            var repeated = com.slvniubi1.recursivecraft.plan.RecipeComparison.compare(
                    planner, stairs, 4, "", null);
            boolean repeatOk = repeated.currentId().equals(result.currentId())
                    && repeated.options().size() == result.options().size();
            if (repeatOk) {
                for (int i = 0; i < result.options().size(); i++) {
                    var before = result.options().get(i);
                    var after = repeated.options().get(i);
                    if (!before.id().equals(after.id())
                            || !before.label().getString().equals(after.label().getString())
                            || before.perCraft() != after.perCraft()
                            || before.baseUnits() != after.baseUnits()
                            || before.totalCrafts() != after.totalCrafts()
                            || before.craftSteps() != after.craftSteps()
                            || before.manualSteps() != after.manualSteps()
                            || before.best() != after.best()
                            || before.current() != after.current()
                            || before.bases().size() != after.bases().size()
                            || before.stations().size() != after.stations().size()) {
                        repeatOk = false;
                        break;
                    }
                    for (int j = 0; j < before.bases().size(); j++) {
                        var oldBase = before.bases().get(j);
                        var newBase = after.bases().get(j);
                        if (oldBase.stack().getItem() != newBase.stack().getItem()
                                || oldBase.amount() != newBase.amount()) {
                            repeatOk = false;
                            break;
                        }
                    }
                    for (int j = 0; repeatOk && j < before.stations().size(); j++) {
                        var oldStation = before.stations().get(j);
                        var newStation = after.stations().get(j);
                        if (!oldStation.name().equals(newStation.name())
                                || oldStation.crafts() != newStation.crafts()
                                || !oldStation.fuel().equals(newStation.fuel())) {
                            repeatOk = false;
                        }
                    }
                    if (!repeatOk) break;
                }
            }

            // 两条包往返
            var payload = com.slvniubi1.recursivecraft.network.RecipeComparisonPayload.from(result);
            var request = new com.slvniubi1.recursivecraft.network.CompareRecipesPayload(
                    new ItemStack(stairs), 4, result.currentId());
            boolean payloadOk;
            boolean requestOk;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.RecipeComparisonPayload.CODEC.encode(buf, payload);
                var decoded = com.slvniubi1.recursivecraft.network.RecipeComparisonPayload.CODEC.decode(buf);
                payloadOk = decoded.options().size() == payload.options().size()
                        && decoded.count() == 4
                        && decoded.target().getItem() == stairs
                        && decoded.options().get(0).id().equals(payload.options().get(0).id())
                        && decoded.options().get(0).bases().size()
                            == payload.options().get(0).bases().size()
                        && decoded.options().get(0).baseUnits() == payload.options().get(0).baseUnits()
                        && !decoded.options().get(0).label().getString().isBlank();

                com.slvniubi1.recursivecraft.network.CompareRecipesPayload.CODEC.encode(buf, request);
                var decodedReq =
                        com.slvniubi1.recursivecraft.network.CompareRecipesPayload.CODEC.decode(buf);
                requestOk = decodedReq.count() == 4
                        && decodedReq.target().getItem() == stairs
                        && decodedReq.recipeId().equals(result.currentId());
            } finally {
                buf.release();
            }

            boolean arithmeticOk = com.slvniubi1.recursivecraft.plan.RecipeComparison
                    .arithmeticSelfTest();
            boolean ok = listed && currentOk && sumOk && noManual && different
                    && bestOk && pinnedOk && repeatOk && payloadOk && requestOk && arithmeticOk;
            System.out.println("[RCC] recipe compare selftest: " + (ok ? "OK" : "MISMATCH")
                    + " options=" + result.options().size()
                    + " current=" + shortId(result.currentId())
                    + " best=" + shortId(result.options().stream()
                            .filter(com.slvniubi1.recursivecraft.plan.RecipeComparison.Option::best)
                            .map(com.slvniubi1.recursivecraft.plan.RecipeComparison.Option::id)
                            .findFirst().orElse("?"))
                    + " units=" + min + ".." + max
                    + " listed=" + listed + " sum=" + sumOk + " diff=" + different
                    + " bestIsMin=" + bestOk + " pinned=" + pinnedOk + " repeat=" + repeatOk
                    + " payload=" + payloadOk + " request=" + requestOk
                    + " arithmetic=" + arithmeticOk);
        } catch (Throwable t) {
            System.out.println("[RCC] recipe compare selftest failed: " + t);
            t.printStackTrace(System.out);
        }
    }

    /** 只留配方 id 的路径部分，日志不至于被命名空间撑长 */
    private static String shortId(String id) {
        if (id == null || id.isEmpty()) return "?";
        int slash = id.indexOf(':');
        return slash < 0 ? id : id.substring(slash + 1);
    }

    /** 找树里代表目标物品、且真的需要合成的第一行。 */
    private static CraftPlanner.Line stairsLine(CraftPlanner.Plan plan, Item item) {        for (CraftPlanner.Line line : plan.lines) {
            if (line.stack().getItem() == item && !line.station().isEmpty()
                    && (line.kind() == CraftPlanner.Kind.ROOT
                        || line.kind() == CraftPlanner.Kind.CRAFT)) {
                return line;
            }
        }
        return null;
    }

    /**
     * 0.10 清单自检：纯逻辑增删改、满员保护、多目标合并、两个新包的编解码往返。
     *
     * <p>无头环境没有玩家，所以不测玩家的持久化存档，只测与存档无关的部分；
     * 数量和合并的数学结果可以精确断言。</p>
     */
    private static void listSelfTest(net.minecraft.server.MinecraftServer server) {
        try {
            var level = server.overworld();
            Item iron = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:iron_ingot"));
            Item stick = BuiltInRegistries.ITEM.get(ResourceLocation.parse("minecraft:stick"));

            // 1) 增删改：同一物品覆盖数量，不重复占位
            java.util.List<ItemStack> items = new java.util.ArrayList<>();
            var add = com.slvniubi1.recursivecraft.plan.CraftList.put(items, new ItemStack(iron), 10);
            var update = com.slvniubi1.recursivecraft.plan.CraftList.put(items, new ItemStack(iron), 20);
            var addSecond = com.slvniubi1.recursivecraft.plan.CraftList.put(items, new ItemStack(stick), 5);
            boolean crud = add == com.slvniubi1.recursivecraft.plan.CraftList.PutResult.ADDED
                    && update == com.slvniubi1.recursivecraft.plan.CraftList.PutResult.UPDATED
                    && addSecond == com.slvniubi1.recursivecraft.plan.CraftList.PutResult.ADDED
                    && items.size() == 2
                    && items.get(0).getItem() == iron && items.get(0).getCount() == 20
                    && com.slvniubi1.recursivecraft.plan.CraftList.remove(items, 1)
                    && items.size() == 1;

            // 2) 满员保护：第 25 个不同物品要被拒绝，已有数量不受影响
            java.util.List<ItemStack> cappedList = new java.util.ArrayList<>();
            int max = com.slvniubi1.recursivecraft.plan.CraftList.MAX_ITEMS;
            java.util.List<Item> pool = BuiltInRegistries.ITEM.stream()
                    .filter(i -> i != net.minecraft.world.item.Items.AIR)
                    .limit(max + 1)
                    .toList();
            for (int i = 0; i < max && i < pool.size(); i++) {
                com.slvniubi1.recursivecraft.plan.CraftList.put(cappedList, new ItemStack(pool.get(i)), 1);
            }
            boolean capped = cappedList.size() == max
                    && com.slvniubi1.recursivecraft.plan.CraftList.put(cappedList,
                            new ItemStack(pool.get(max)), 1)
                        == com.slvniubi1.recursivecraft.plan.CraftList.PutResult.FULL;

            // 3) 多目标合并：铁锭 10 + 5 只需要 15 个粗铁，而不是 10 和 5 各算一遍
            var multi = new CraftPlanner(level, null).run(java.util.List.of(
                    new ItemStack(iron, 10), new ItemStack(iron, 5)));
            long raw = multi.baseNeeded.getOrDefault(net.minecraft.world.item.Items.RAW_IRON, 0L);
            boolean merged = multi.roots.size() == 2 && raw == 15
                    && multi.lines.stream().filter(l ->
                            l.kind() == CraftPlanner.Kind.ROOT).count() == 2;

            // 4) 清单 payload 往返（多目标 + 空清单）
            java.util.List<ItemStack> targets = java.util.List.of(
                    new ItemStack(iron, 10), new ItemStack(stick, 8));
            var plan = new CraftPlanner(level, null).run(targets);
            var payload = com.slvniubi1.recursivecraft.network.CraftTreePayload.fromList(
                    plan, targets, java.util.Set.of());

            boolean listRoundtrip;
            boolean emptyRoundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf buf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, payload);
                var decoded = com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);
                listRoundtrip = decoded.list()
                        && decoded.targets().size() == 2
                        && decoded.targets().get(1).count() == 8
                        && decoded.targets().get(1).stack().getItem() == stick
                        && decoded.entries().size() == payload.entries().size()
                        && decoded.bases().size() == payload.bases().size();

                var empty = com.slvniubi1.recursivecraft.network.CraftTreePayload.emptyList();
                com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.encode(buf, empty);
                var decodedEmpty =
                        com.slvniubi1.recursivecraft.network.CraftTreePayload.CODEC.decode(buf);
                emptyRoundtrip = decodedEmpty.list() && decodedEmpty.targets().isEmpty()
                        && decodedEmpty.entries().isEmpty() && decodedEmpty.target().isEmpty();
            } finally {
                buf.release();
            }

            // 5) 清单操作包往返：ADD 带目标与数量，REMOVE 带下标
            var addAction = com.slvniubi1.recursivecraft.network.CraftListActionPayload.add(
                    new ItemStack(iron), 7);
            var removeAction = com.slvniubi1.recursivecraft.network.CraftListActionPayload.remove(3);
            boolean actionRoundtrip;
            net.minecraft.network.RegistryFriendlyByteBuf actionBuf =
                    new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), server.registryAccess());
            try {
                com.slvniubi1.recursivecraft.network.CraftListActionPayload.CODEC.encode(actionBuf, addAction);
                var decodedAdd =
                        com.slvniubi1.recursivecraft.network.CraftListActionPayload.CODEC.decode(actionBuf);
                com.slvniubi1.recursivecraft.network.CraftListActionPayload.CODEC.encode(actionBuf, removeAction);
                var decodedRemove =
                        com.slvniubi1.recursivecraft.network.CraftListActionPayload.CODEC.decode(actionBuf);
                actionRoundtrip = decodedAdd.action()
                        == com.slvniubi1.recursivecraft.network.CraftListActionPayload.Action.ADD
                        && decodedAdd.count() == 7
                        && decodedAdd.target().getItem() == iron
                        && decodedRemove.action()
                        == com.slvniubi1.recursivecraft.network.CraftListActionPayload.Action.REMOVE
                        && decodedRemove.index() == 3;
            } finally {
                actionBuf.release();
            }

            boolean ok = crud && capped && merged && listRoundtrip && emptyRoundtrip && actionRoundtrip;
            System.out.println("[RCC] craft list selftest: " + (ok ? "OK" : "MISMATCH")
                    + " crud=" + crud + " capped=" + capped
                    + " merged=" + merged + "(raw=" + raw + ")"
                    + " payload=" + listRoundtrip + " empty=" + emptyRoundtrip
                    + " action=" + actionRoundtrip);
        } catch (Throwable t) {
            System.out.println("[RCC] craft list selftest failed: " + t);
        }
    }

    private int rsPhase = -1;
    private int rsDelay;
    private net.minecraft.core.BlockPos rsControllerPos;
    private net.minecraft.core.BlockPos rsStoragePos;
    private net.minecraft.core.BlockPos rsCrafterPos;
    private net.minecraft.world.level.block.Block rsCrafterBlock;
    private net.minecraft.core.BlockPos rsCablePos;
    private net.minecraft.world.level.block.Block rsCableBlock;
    /** 0.13：第二张互不相连的网络，用来验证聚合 */
    private net.minecraft.core.BlockPos rsController2Pos;
    private net.minecraft.core.BlockPos rsStorage2Pos;
    private net.minecraft.core.BlockPos rsCable2Pos;

    /**
     * 无头验证 RS 链路，两阶段：
     *
     * <p>阶段 0（网络建立后）：读库存 → 验证无样板守卫 → 往自动合成器注入
     * 「1 原木 → 4 木板」的真样板。</p>
     * <p>阶段 1（再等 20 tick）：真正提交一次合成，检查任务入队与取消。</p>
     */
    private void refinedStorageSelfTest(net.minecraft.server.level.ServerLevel level) {
        if (!net.neoforged.fml.ModList.get().isLoaded("refinedstorage")) {
            System.out.println("[RCC] RS selftest skipped (refinedstorage not loaded)");
            return;
        }
        rsControllerPos = new net.minecraft.core.BlockPos(8, 120, 8);
        rsStoragePos = rsControllerPos.south().east();
        rsCrafterPos = rsControllerPos.south(2);
        rsCablePos = rsControllerPos.south();
        // 第二张网络放在 7 格之外，不与主网络接触；使用与主网络相同的控制器→线缆→存储布局。
        rsController2Pos = rsControllerPos.offset(7, 0, 0);
        rsCable2Pos = rsController2Pos.south();
        rsStorage2Pos = rsController2Pos.south(2);
        var controller = BuiltInRegistries.BLOCK.get(
                ResourceLocation.parse("refinedstorage:creative_controller"));
        var storageBlock = BuiltInRegistries.BLOCK.get(
                ResourceLocation.parse("refinedstorage:1k_storage_block"));
        var crafter = BuiltInRegistries.BLOCK.get(
                ResourceLocation.parse("refinedstorage:autocrafter"));
        var cable = BuiltInRegistries.BLOCK.get(
                ResourceLocation.parse("refinedstorage:cable"));
        if (controller == net.minecraft.world.level.block.Blocks.AIR
                || storageBlock == net.minecraft.world.level.block.Blocks.AIR
                || crafter == net.minecraft.world.level.block.Blocks.AIR
                || cable == net.minecraft.world.level.block.Blocks.AIR) {
            System.out.println("[RCC] RS selftest skipped (blocks not registered)");
            return;
        }
        level.setBlockAndUpdate(rsControllerPos, controller.defaultBlockState());
        level.setBlockAndUpdate(rsStoragePos, storageBlock.defaultBlockState());
        level.setBlockAndUpdate(rsCrafterPos, crafter.defaultBlockState());
        level.setBlockAndUpdate(rsController2Pos, controller.defaultBlockState());
        level.setBlockAndUpdate(rsStorage2Pos, storageBlock.defaultBlockState());
        rsCrafterBlock = crafter;
        rsCableBlock = cable;

        // 网络在方块实体首次 tick 时才真正建立，等 20 tick 再探测
        rsPhase = 0;
        rsDelay = 20;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(this::onRsProbeTick);
    }

    private void onRsProbeTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (rsPhase < 0) return;
        if (--rsDelay > 0) return;

        var level = event.getServer().overworld();
        boolean finished = false;
        try {
            if (rsPhase == 0) {
                // 机器先就位，最后放线缆：线缆放置时会扫描两侧邻居
                level.setBlockAndUpdate(rsCablePos, rsCableBlock.defaultBlockState());
                level.setBlockAndUpdate(rsCable2Pos, rsCableBlock.defaultBlockState());
                rsPhase = 1;
                // 网络还要再 tick 几轮才认邻居。CI 上 60 tick 偶尔仍不够，
                // 表现为 aggregate 只看到一张非空网络（inserted=0），放到 120 更稳。
                rsDelay = 120;
                return;
            }

            if (rsPhase == 1) {
                System.out.println("[RCC] RS selftest: " + invoke("RefinedStorageStock", "selfTest",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class, Item.class, long.class},
                        level, rsControllerPos, net.minecraft.world.item.Items.DIAMOND, 64L));

                System.out.println("[RCC] RS autocrafting selftest: " + invoke("RefinedStorageAutocrafting",
                        "selfTest",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class, Item.class},
                        level, rsControllerPos, net.minecraft.world.item.Items.DIAMOND_PICKAXE));

                // 0.5 预览：主网络上没有钻石镐的样板，期望 NO_PATTERN（不发异步请求、不抛异常）
                System.out.println("[RCC] RS preview (main net, no pattern): "
                        + invoke("RefinedStorageAutocrafting", "previewBlocking",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class, Item.class, long.class, long.class},
                        level, rsControllerPos, net.minecraft.world.item.Items.DIAMOND_PICKAXE,
                        1L, 3000L));

                System.out.println("[RCC] RS topology: " + invoke("RsPatternProbe", "topology",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos[].class},
                        level, new net.minecraft.core.BlockPos[]{
                                rsControllerPos, rsCablePos, rsStoragePos, rsCrafterPos}));

                System.out.println("[RCC] RS autocrafter empty-slot readback: "
                        + invoke("machine.RefinedStorageAutocrafterReadIntegration", "selfTestEmpty",
                        new Class<?>[]{net.minecraft.server.level.ServerLevel.class,
                                net.minecraft.core.BlockPos.class},
                        level, rsCrafterPos));

                System.out.println("[RCC] RS pattern inject: " + invoke("RsPatternProbe", "inject",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class},
                        level, rsCrafterPos));

                // Read the same real pattern back through the production read-only adapter.
                System.out.println("[RCC] RS autocrafter pattern readback: "
                        + invoke("machine.RefinedStorageAutocrafterReadIntegration", "selfTestRead",
                        new Class<?>[]{net.minecraft.server.level.ServerLevel.class,
                                net.minecraft.core.BlockPos.class},
                        level, rsCrafterPos));

                System.out.println("[RCC] RS autocrafter invalid-pattern readback: "
                        + invoke("machine.RefinedStorageAutocrafterReadIntegration", "selfTestInvalidPattern",
                        new Class<?>[]{net.minecraft.server.level.ServerLevel.class,
                                net.minecraft.core.BlockPos.class},
                        level, rsCrafterPos));

                // 0.13 多网络聚合：往第二张网络注入只属于它的物品，再从主网络位置扫描
                System.out.println("[RCC] RS autocrafter multi-output readback: "
                        + invoke("machine.RefinedStorageAutocrafterReadIntegration", "selfTestMultiOutput",
                        new Class<?>[]{net.minecraft.server.level.ServerLevel.class,
                                net.minecraft.core.BlockPos.class},
                        level, rsCrafterPos));

                System.out.println("[RCC] RS stock aggregate selftest: "
                        + invoke("RefinedStorageStock", "aggregateSelfTest",
                        new Class<?>[]{net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class, net.minecraft.core.BlockPos.class,
                                Item.class, long.class},
                        level, rsControllerPos, rsController2Pos,
                        net.minecraft.world.item.Items.GOLD_INGOT, 32L));

                rsPhase = 2;
                rsDelay = 20;
                return;
            }

            System.out.println("[RCC] RS autocraft submit: " + invoke("RsPatternProbe", "probe",
                    new Class<?>[]{net.minecraft.world.level.Level.class,
                            net.minecraft.core.BlockPos.class, Item.class, long.class},
                    level, rsCrafterPos, net.minecraft.world.item.Items.OAK_PLANKS, 4L));

            // 0.9 样板覆盖：注入过原木→木板样板，期望木板有、钻石镐没有
            System.out.println("[RCC] RS pattern coverage: "
                    + invoke("RefinedStorageAutocrafting", "selfTestPatterns",
                    new Class<?>[]{net.minecraft.world.level.Level.class,
                            net.minecraft.core.BlockPos.class, Item.class, Item.class},
                    level, rsCrafterPos, net.minecraft.world.item.Items.OAK_PLANKS,
                    net.minecraft.world.item.Items.DIAMOND_PICKAXE));
            finished = true;
        } catch (Throwable t) {
            System.out.println("[RCC] RS selftest failed: " + t);
            t.printStackTrace(System.out);
            finished = true;
        } finally {
            if (finished) {
                rsPhase = -1;
                level.removeBlock(rsControllerPos, false);
                level.removeBlock(rsStoragePos, false);
                level.removeBlock(rsCrafterPos, false);
                level.removeBlock(rsControllerPos.south(), false);
                level.removeBlock(rsController2Pos, false);
                level.removeBlock(rsStorage2Pos, false);
                if (rsCable2Pos != null) {
                    level.removeBlock(rsCable2Pos, false);
                }
            }
        }
    }

    /** 反射调用 integration 包里的桥接方法，RS 缺席时不影响主类加载 */
    private static Object invoke(String simpleName, String method, Class<?>[] types, Object... args)
            throws ReflectiveOperationException {
        Class<?> bridge = Class.forName("com.slvniubi1.recursivecraft.integration." + simpleName);
        return bridge.getMethod(method, types).invoke(null, args);
    }
}
