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
 * 每个玩家独立的 RS 工作站绑定表。
 * 只保存维度、方块坐标和玩家自定义名称，不缓存 Network 对象；
 * 网络重建或服务器重启后会按坐标重新解析。
 */
public final class BoundWorkstationStore {
    private static final String KEY = "recursivecraft_bound_workstations";
    private static final String SELECTED = "recursivecraft_selected_workstation";
    public static final int MAX_STATIONS = 8;

    public record Station(String name, ResourceLocation dimension, BlockPos pos) {}

    private BoundWorkstationStore() {}

    public static List<Station> get(ServerPlayer player) {
        List<Station> out = new ArrayList<>();
        if (player == null) return out;
        ListTag list = player.getPersistentData().getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            String name = normalizeName(tag.getString("name"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (name == null || dimension == null || !tag.contains("pos", Tag.TAG_LONG)) continue;
            Station station = new Station(name, dimension, BlockPos.of(tag.getLong("pos")));
            int existing = indexOf(out, name);
            if (existing >= 0) out.set(existing, station);
            else if (out.size() < MAX_STATIONS) out.add(station);
        }
        return out;
    }

    public static String normalizeName(String raw) {
        if (raw == null) return null;
        String name = raw.trim().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > 24) return null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c)) return null;
        }
        return name;
    }

    public static boolean bind(ServerPlayer player, String rawName, ResourceLocation dimension, BlockPos pos) {
        if (player == null || dimension == null || pos == null) return false;
        String name = normalizeName(rawName);
        if (name == null) return false;
        List<Station> stations = new ArrayList<>(get(player));
        int index = indexOf(stations, name);
        if (index < 0 && stations.size() >= MAX_STATIONS) return false;
        Station station = new Station(name, dimension, pos.immutable());
        if (index >= 0) stations.set(index, station);
        else stations.add(station);
        save(player, stations);
        if (player.getPersistentData().getString(SELECTED).isEmpty()) select(player, name);
        return true;
    }

    public static boolean select(ServerPlayer player, String rawName) {
        if (player == null) return false;
        String name = normalizeName(rawName);
        if (name == null || indexOf(get(player), name) < 0) return false;
        player.getPersistentData().putString(SELECTED, name);
        return true;
    }

    public static Station selected(ServerPlayer player) {
        if (player == null) return null;
        List<Station> stations = get(player);
        String selected = player.getPersistentData().getString(SELECTED);
        for (Station station : stations) {
            if (station.name().equals(selected)) return station;
        }
        return stations.isEmpty() ? null : stations.get(0);
    }

    public static boolean remove(ServerPlayer player, String rawName) {
        if (player == null) return false;
        String name = normalizeName(rawName);
        if (name == null) return false;
        List<Station> stations = new ArrayList<>(get(player));
        int index = indexOf(stations, name);
        if (index < 0) return false;
        stations.remove(index);
        save(player, stations);
        if (name.equals(player.getPersistentData().getString(SELECTED))) {
            player.getPersistentData().remove(SELECTED);
            if (!stations.isEmpty()) select(player, stations.get(0).name());
        }
        return true;
    }

    private static int indexOf(List<Station> stations, String name) {
        for (int i = 0; i < stations.size(); i++) {
            if (stations.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private static void save(ServerPlayer player, List<Station> stations) {
        ListTag list = new ListTag();
        for (Station station : stations) {
            CompoundTag tag = new CompoundTag();
            tag.putString("name", station.name());
            tag.putString("dimension", station.dimension().toString());
            tag.putLong("pos", station.pos().asLong());
            list.add(tag);
        }
        player.getPersistentData().put(KEY, list);
    }
}
