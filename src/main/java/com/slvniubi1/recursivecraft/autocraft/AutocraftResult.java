package com.slvniubi1.recursivecraft.autocraft;

/**
 * 自动合成提交结果。不含任何 Refined Storage 类型，
 * 因此可以在 RS 缺席时安全地被命令层引用。
 *
 * @param detail 失败时的补充说明（异常信息等），成功时为空串
 */
public record AutocraftResult(Status status, int patternsForTarget, int patternsTotal, String detail) {

    public enum Status {
        /** 任务已创建 */
        SUBMITTED,
        /** 同种物品的同类任务正在跑，数量会合并 */
        ALREADY_RUNNING,
        /** 网络库存已满足请求，无需创建任务 */
        ALREADY_SATISFIED,
        /** 网络里没有足够的基础材料，也补不出缺口 */
        MISSING_RESOURCES,
        /** 网络里有样板，但没有这个物品的样板 */
        NO_PATTERN,
        /** 附近没有已成网的控制网络 */
        NO_NETWORK,
        /** 网络存在但缺少自动合成组件（异常状态） */
        NO_COMPONENT,
        /** 调用 RS 时抛出意外异常 */
        ERROR
    }

    public static AutocraftResult of(Status status, int patternsForTarget, int patternsTotal) {
        return new AutocraftResult(status, patternsForTarget, patternsTotal, "");
    }

    public static AutocraftResult satisfied(long stored) {
        return new AutocraftResult(Status.ALREADY_SATISFIED, 0, 0, Long.toString(Math.max(0L, stored)));
    }

    public static AutocraftResult error(String detail) {
        return new AutocraftResult(Status.ERROR, 0, 0, detail == null ? "" : detail);
    }
}
