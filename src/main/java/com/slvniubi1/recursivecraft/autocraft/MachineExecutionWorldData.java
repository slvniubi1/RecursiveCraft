package com.slvniubi1.recursivecraft.autocraft;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.server.MinecraftServer;

/**
 * Single world-level persistence root for machine task snapshots, dependency edges,
 * and verified output escrow. Live adapter objects are intentionally reconstructed
 * only by a fresh plan; interrupted tasks fail closed during restore.
 */
public final class MachineExecutionWorldData extends SavedData {
    private static final String DATA_NAME = "recursivecraft_machine_execution";
    private static final Factory<MachineExecutionWorldData> FACTORY =
            new Factory<>(MachineExecutionWorldData::new, MachineExecutionWorldData::load, null);

    private CompoundTag snapshot = emptySnapshot();
    private boolean restored;

    private MachineExecutionWorldData() {}

    private MachineExecutionWorldData(CompoundTag snapshot) {
        this.snapshot = snapshot.copy();
    }

    private static CompoundTag emptySnapshot() {
        CompoundTag root = new CompoundTag();
        root.putInt("schema", 1);
        root.put("tasks", new net.minecraft.nbt.ListTag());
        root.put("dependencies", MachineExecutionDependencyGraph.empty().saveSnapshot());
        root.put("outputs", new net.minecraft.nbt.ListTag());
        return root;
    }

    private static MachineExecutionWorldData load(CompoundTag tag, HolderLookup.Provider registries) {
        return new MachineExecutionWorldData(tag);
    }

    public static MachineExecutionWorldData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public void restoreOnce(MinecraftServer server) {
        if (restored || server == null || !server.isSameThread()) return;
        restored = true;
        if (!MachineExecutionTaskManager.restoreWorldSnapshot(snapshot,
                server.registryAccess(), Math.max(0, server.overworld().getGameTime()))) {
            System.err.println("[RCC] machine world snapshot rejected; no partial task state restored");
            MachineExecutionTaskManager.resetAfterRejectedWorldSnapshot();
        } else {
            System.out.println("[RCC] machine world snapshot restored");
        }
    }

    public void capture(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        CompoundTag next = MachineExecutionTaskManager.saveWorldSnapshot(server.registryAccess());
        if (!next.equals(snapshot)) {
            snapshot = next;
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.merge(snapshot);
        return tag;
    }
}
