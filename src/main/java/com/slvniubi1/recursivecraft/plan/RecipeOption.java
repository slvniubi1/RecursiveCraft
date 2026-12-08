package com.slvniubi1.recursivecraft.plan;

import net.minecraft.network.chat.Component;

/**
 * 一次「这个物品还能用什么配方」的候选描述。
 *
 * <p>{@code id} 是配方注册 id（{@code minecraft:stone_stairs_from_stone_stonecutting}），
 * {@code label} 是给玩家看的短描述（「切石机 · 石头 ×1」）。</p>
 *
 * <p>label 用 {@link Component} 而不是字符串：物品名是翻译键，服务端解析成
 * 「Raw Iron」后发给中文客户端就再也变不回来了；保留 Component 让客户端按自己的
 * 语言渲染。它随树一起过网络，id 用于回传选择。</p>
 */
public record RecipeOption(String id, Component label) {}
