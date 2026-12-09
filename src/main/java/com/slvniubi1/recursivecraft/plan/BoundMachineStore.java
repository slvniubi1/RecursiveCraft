package com.slvniubi1.recursivecraft.plan;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * 独立的模组机器绑定表。
 *
 * <p>与 BoundWorkstationStore（RS 网络绑定）完全分离。这里只保存机器位置，
 * 不缓存方块实体、菜单或网络对象；区块未加载时也不会主动强制加载。</p>
 */
public final class BoundMachineStore {
    private static final String KEY = "recursivecraft_bound_machines";
    private static final String SELECTED = "recursivecraft_selected_machine";
    public static final int MAX_MACHINES = 32;

    public record Machine(String name, ResourceLocation dimension, BlockPos pos,
                          ResourceLocation blockId) {}

    private BoundMachineStore() {}

    public static List<Machine> get(ServerPlayer player) {
        List<Machine> out = new ArrayList<>();
        if (player == null) return out;
        ListTag list = player.getPersistentData().getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && out.size() < MAX_MACHINES; i++) {
            CompoundTag tag = list.getCompound(i);
            String name = BoundWorkstationStore.normalizeName(tag.getString("name"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            ResourceLocation blockId = ResourceLocation.tryParse(tag.getString("block"));
            if (name == null || dimension == null || blockId == null
                    || !tag.contains("pos", Tag.TAG_LONG)) continue;
            Machine machine = new Machine(name, dimension, BlockPos.of(tag.getLong("pos")), blockId);
            if (indexOf(out, name) < 0) out.add(machine);
        }
        return List.copyOf(out);
    }

    public static boolean bind(ServerPlayer player, String rawName, ResourceLocation dimension,
                               BlockPos pos, ResourceLocation blockId) {
        if (player == null || dimension == null || pos == null || blockId == null) return false;
        String name = BoundWorkstationStore.normalizeName(rawName);
        if (name == null) return false;
        List<Machine> machines = new ArrayList<>(get(player));
        int index = indexOf(machines, name);
        if (index < 0 && machines.size() >= MAX_MACHINES) return false;
        Machine machine = new Machine(name, dimension, pos.immutable(), blockId);
        if (index >= 0) machines.set(index, machine);
        else machines.add(machine);
        save(player, machines);
        if (player.getPersistentData().getString(SELECTED).isEmpty()) select(player, name);
        return true;
    }

    public static Machine selected(ServerPlayer player) {
        if (player == null) return null;
        List<Machine> machines = get(player);
        String selected = player.getPersistentData().getString(SELECTED);
        for (Machine machine : machines) {
            if (machine.name().equalsIgnoreCase(selected)) return machine;
        }
        return null;
    }

    public static boolean select(ServerPlayer player, String rawName) {
        if (player == null) return false;
        String name = BoundWorkstationStore.normalizeName(rawName);
        if (name == null || indexOf(get(player), name) < 0) return false;
        player.getPersistentData().putString(SELECTED, name);
        return true;
    }

    public static boolean remove(ServerPlayer player, String rawName) {
        if (player == null) return false;
        String name = BoundWorkstationStore.normalizeName(rawName);
        if (name == null) return false;
        List<Machine> machines = new ArrayList<>(get(player));
        int index = indexOf(machines, name);
        if (index < 0) return false;
        machines.remove(index);
        save(player, machines);
        if (name.equalsIgnoreCase(player.getPersistentData().getString(SELECTED))) {
            player.getPersistentData().remove(SELECTED);
            if (!machines.isEmpty()) select(player, machines.get(0).name());
        }
        return true;
    }

    private static int indexOf(List<Machine> machines, String name) {
        for (int i = 0; i < machines.size(); i++) {
            if (machines.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private static void save(ServerPlayer player, List<Machine> machines) {
        ListTag list = new ListTag();
        for (Machine machine : machines) {
            CompoundTag tag = new CompoundTag();
            tag.putString("name", machine.name());
            tag.putString("dimension", machine.dimension().toString());
            tag.putLong("pos", machine.pos().asLong());
            tag.putString("block", machine.blockId().toString());
            list.add(tag);
        }
        player.getPersistentData().put(KEY, list);
    }
}
