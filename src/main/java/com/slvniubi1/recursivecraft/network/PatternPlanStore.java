package com.slvniubi1.recursivecraft.network;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * 玩家自己的样板方案库（0.16）。
 *
 * <p>和合成清单一样存在 {@code player.dat} 的 persistentData 里，跨重启保留；
 * 只在服务端主线程调用（网络包 enqueueWork 与命令都满足）。</p>
 */
public final class PatternPlanStore {

    private static final String KEY = "recursivecraft_pattern_plans";

    public enum PutResult { ADDED, UPDATED, FULL }

    private PatternPlanStore() {}

    public static List<PatternPlan.Plan> get(ServerPlayer player) {
        if (player == null) return List.of();
        return PatternPlan.fromJsonList(player.getPersistentData().getString(KEY));
    }

    public static PutResult put(ServerPlayer player, PatternPlan.Plan plan) {
        if (player == null) return PutResult.FULL;
        List<PatternPlan.Plan> plans = new ArrayList<>(get(player));
        for (int i = 0; i < plans.size(); i++) {
            if (plans.get(i).name().equals(plan.name())) {
                plans.set(i, plan);
                save(player, plans);
                return PutResult.UPDATED;
            }
        }
        if (plans.size() >= PatternPlan.MAX_PLANS) return PutResult.FULL;
        plans.add(plan);
        save(player, plans);
        return PutResult.ADDED;
    }

    public static boolean remove(ServerPlayer player, String name) {
        if (player == null || name == null) return false;
        List<PatternPlan.Plan> plans = new ArrayList<>(get(player));
        boolean removed = plans.removeIf(plan -> plan.name().equals(name));
        if (removed) save(player, plans);
        return removed;
    }

    public static void clear(ServerPlayer player) {
        if (player != null) player.getPersistentData().remove(KEY);
    }

    private static void save(ServerPlayer player, List<PatternPlan.Plan> plans) {
        player.getPersistentData().putString(KEY, PatternPlan.toJsonList(plans));
    }
}
