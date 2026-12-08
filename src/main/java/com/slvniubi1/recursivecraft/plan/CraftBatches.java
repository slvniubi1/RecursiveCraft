package com.slvniubi1.recursivecraft.plan;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 合成清单批次库（0.28）。
 *
 * <p>原来的合成清单只有一份，下次「＋清单」会覆盖它。批次库把整份清单存成可命名的
 * 一份份「批次」，随时保存、加载、删除——例如「主基地自动化」「下界交通」各存一份，
 * 切换项目时一键载入，不用每次重新点目标。</p>
 *
 * <p>纯逻辑，不碰玩家、存档与网络，可在无头环境自检。</p>
 */
public final class CraftBatches {

    public static final int MAX_BATCHES = 12;
    public static final int MAX_NAME = 24;

    public enum PutResult { ADDED, UPDATED, FULL, INVALID }

    /** 一份命名批次：名字 + 整份清单的目标（每个已按 CraftList 规则限量）。 */
    public record Batch(String name, List<ItemStack> items) {

        public int kinds() {
            return items.size();
        }

        public long total() {
            long n = 0;
            for (ItemStack stack : items) n += stack.getCount();
            return n;
        }
    }

    private CraftBatches() {}

    /** 校验并规范化名字：去掉首尾与多余空白，拒绝空名、超长与控制字符。 */
    public static String normalizeName(String raw) {
        if (raw == null) return null;
        String name = raw.trim().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > MAX_NAME) return null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F) return null;
        }
        return name;
    }

    /** 同名覆盖，否则新增。返回是否真的发生了变化。 */
    public static PutResult put(List<Batch> batches, Batch batch) {
        if (batch == null || normalizeName(batch.name()) == null) return PutResult.INVALID;
        for (int i = 0; i < batches.size(); i++) {
            if (batches.get(i).name().equals(batch.name())) {
                batches.set(i, batch);
                return PutResult.UPDATED;
            }
        }
        if (batches.size() >= MAX_BATCHES) return PutResult.FULL;
        batches.add(batch);
        return PutResult.ADDED;
    }

    public static boolean remove(List<Batch> batches, String name) {
        if (name == null) return false;
        return batches.removeIf(batch -> batch.name().equals(name));
    }

    public static Batch find(List<Batch> batches, String name) {
        if (name == null) return null;
        for (Batch batch : batches) {
            if (batch.name().equals(name)) return batch;
        }
        return null;
    }
}
