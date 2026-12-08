package com.slvniubi1.recursivecraft.autocraft;

/**
 * 网络里正在进行的自动合成任务（展示用快照）。
 *
 * @param label   物品显示名（非物品资源退回原始字符串）
 * @param amount  任务总量
 * @param state   RS 任务状态枚举名
 * @param percent 完成百分比（0–100，向下取整）
 */
public record AutocraftTask(String label, long amount, String state, int percent) {
}
