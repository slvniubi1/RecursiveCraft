package com.slvniubi1.recursivecraft.network;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * 客户端入口隔离层。
 *
 * <p>专用服务器上 {@code dist} 不是 CLIENT，下面的分支不会执行，
 * 因此 {@code client} 包里的 Minecraft 客户端类不会被加载。</p>
 */
public final class ClientBridge {

    private ClientBridge() {}

    public static void machineStatus(MachineStatusPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.MachineStatusScreen.update(payload);
        }
    }

    public static void machineWorkstations(MachineWorkstationListPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.MachineWorkstationScreen.update(payload);
        }
    }

    public static void workstations(WorkstationListPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.WorkstationScreen.update(payload);
        }
    }

    public static void open(CraftTreePayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.open(payload);
        }
    }

    public static void reply(AutocraftReplyPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.reply(payload);
        }
    }

    public static void openCompare(RecipeComparisonPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.openCompare(payload);
        }
    }

    public static void plans(PatternPlanListPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.plans(payload);
        }
    }

    public static void machineTasks(MachineTasksPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.MachineTasksClientState.update(payload);
            com.slvniubi1.recursivecraft.client.MachineTasksScreen.update(payload);
        }
    }

    public static void tasks(TasksPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.tasks(payload);
        }
    }

    public static void batchPreview(BatchPreviewPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.batchPreview(payload);
        }
    }

    public static void orderAudit(OrderAuditPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.orderAudit(payload);
        }
    }

    public static void restock(RestockListPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.restock(payload);
        }
    }

    public static void patternMatch(PatternMatchPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.patternMatch(payload);
        }
    }

    public static void craftBatches(CraftBatchListPayload payload) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.slvniubi1.recursivecraft.client.ClientTreeHook.craftBatches(payload);
        }
    }
}
