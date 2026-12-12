package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry for built-in and third-party patternless recipe adapters.
 *
 * <p>Preview selects the adapter that can actually fulfil the request. Once
 * selected, submission never falls through to another adapter after a failure.</p>
 */
public final class PatternlessRecipeAdapters {
    private static final List<PatternlessRecipeAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    static {
        register(new PatternlessRecipeAdapter() {
            @Override public String id() { return "recursivecraft:crafting"; }
            @Override public AutocraftPreview preview(Network n, ServerLevel l, Item i, long a) {
                return PatternlessCrafting.preview(n, l, i, a);
            }
            @Override public AutocraftResult submit(Network n, ServerLevel l, Item i, long a, Actor actor) {
                return PatternlessCrafting.submit(n, l, i, a, actor);
            }
        });
        register(new PatternlessRecipeAdapter() {
            @Override public String id() { return "recursivecraft:single_input"; }
            @Override public AutocraftPreview preview(Network n, ServerLevel l, Item i, long a) {
                return PatternlessCooking.preview(n, l, i, a);
            }
            @Override public AutocraftResult submit(Network n, ServerLevel l, Item i, long a, Actor actor) {
                return PatternlessCooking.submit(n, l, i, a, actor);
            }
        });
        register(new PatternlessRecipeAdapter() {
            @Override public String id() { return "recursivecraft:smithing"; }
            @Override public AutocraftPreview preview(Network n, ServerLevel l, Item i, long a) {
                return PatternlessSmithing.preview(n, l, i, a);
            }
            @Override public AutocraftResult submit(Network n, ServerLevel l, Item i, long a, Actor actor) {
                return PatternlessSmithing.submit(n, l, i, a, actor);
            }
        });
    }

    private PatternlessRecipeAdapters() {}

    /** Register an adapter. Duplicate identifiers are rejected atomically. */
    public static synchronized void register(PatternlessRecipeAdapter adapter) {
        if (adapter == null || adapter.id() == null || adapter.id().isBlank()) {
            throw new IllegalArgumentException("Patternless adapter and its id must be non-null");
        }
        for (PatternlessRecipeAdapter existing : ADAPTERS) {
            if (existing.id().equals(adapter.id())) {
                throw new IllegalArgumentException("Duplicate patternless adapter id: " + adapter.id());
            }
        }
        ADAPTERS.add(adapter);
    }

    /** Immutable snapshot of currently registered adapters. */
    public static List<PatternlessRecipeAdapter> all() {
        return List.copyOf(ADAPTERS);
    }

    private record Candidate(PatternlessRecipeAdapter adapter, AutocraftPreview preview) {}

    /**
     * Prefer an executable plan over a missing-material plan from any adapter.
     * Registration order is retained only as a deterministic tie-breaker.
     */
    private static Candidate bestCandidate(Network network, ServerLevel level, Item target, long amount) {
        Candidate bestSuccess = null;
        Candidate bestMissing = null;
        Candidate firstSupported = null;
        AutocraftPreview firstFailure = null;
        for (PatternlessRecipeAdapter adapter : ADAPTERS) {
            try {
                AutocraftPreview result = adapter.preview(network, level, target, amount);
                if (result == null || result.type() == AutocraftPreview.Type.ERROR) continue;
                Candidate candidate = new Candidate(adapter, result);
                if (firstSupported == null) firstSupported = candidate;
                if (result.type() == AutocraftPreview.Type.SUCCESS) {
                    if (bestSuccess == null) bestSuccess = candidate;
                } else if (result.type() == AutocraftPreview.Type.MISSING && bestMissing == null) {
                    bestMissing = candidate;
                }
            } catch (RuntimeException exception) {
                if (firstFailure == null) {
                    firstFailure = AutocraftPreview.error("适配器 " + adapter.id() + " 预览失败: "
                            + exception.getClass().getSimpleName()
                            + (exception.getMessage() == null ? "" : ": " + exception.getMessage()));
                }
            }
        }
        if (bestSuccess != null) return bestSuccess;
        if (bestMissing != null) return bestMissing;
        if (firstSupported != null) return firstSupported;
        return firstFailure == null ? null : new Candidate(null, firstFailure);
    }

    static AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount) {
        Candidate candidate = bestCandidate(network, level, target, amount);
        return candidate == null
                ? AutocraftPreview.error("没有找到支持该物品的配方（原版工作台、熔炉/烟熏炉/高炉或锻造台）")
                : candidate.preview();
    }

    static AutocraftResult submit(Network network, ServerLevel level, Item target, long amount, Actor actor) {
        Candidate candidate = bestCandidate(network, level, target, amount);
        if (candidate == null) {
            return AutocraftResult.error("没有已注册的适配器支持该配方");
        }
        if (candidate.adapter() == null) {
            return AutocraftResult.error(candidate.preview().detail());
        }
        if (candidate.preview().type() != AutocraftPreview.Type.SUCCESS) {
            AutocraftPreview preview = candidate.preview();
            return switch (preview.type()) {
                case MISSING -> AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
                case NO_PATTERN -> AutocraftResult.of(AutocraftResult.Status.NO_PATTERN, 0, 0);
                case NO_NETWORK -> AutocraftResult.of(AutocraftResult.Status.NO_NETWORK, 0, 0);
                case NO_COMPONENT -> AutocraftResult.of(AutocraftResult.Status.NO_COMPONENT, 0, 0);
                case CYCLE -> AutocraftResult.error("样板循环依赖，无法提交自动合成");
                case OVERFLOW -> AutocraftResult.error("请求数量超出可计算范围");
                case CANCELLED -> AutocraftResult.error("自动合成预演已取消或超时");
                case NOT_AVAILABLE -> AutocraftResult.error("RS 当前无法计算该物品的自动合成方案");
                case ERROR -> AutocraftResult.error(preview.detail());
                case SUCCESS -> throw new IllegalStateException("SUCCESS preview should be submitted");
            };
        }
        try {
            AutocraftResult result = candidate.adapter().submit(network, level, target, amount, actor);
            return result == null
                    ? AutocraftResult.error("适配器返回了空提交结果: " + candidate.adapter().id())
                    : result;
        } catch (RuntimeException exception) {
            return AutocraftResult.error("适配器 " + candidate.adapter().id() + " 提交失败: "
                    + exception.getClass().getSimpleName()
                    + (exception.getMessage() == null ? "" : ": " + exception.getMessage()));
        }
    }
}
