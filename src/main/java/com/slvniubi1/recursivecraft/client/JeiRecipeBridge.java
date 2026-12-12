package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.buttons.IButtonState;
import mezz.jei.api.gui.buttons.IIconButtonController;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.inputs.IJeiUserInput;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.advanced.IRecipeButtonControllerFactory;
import mezz.jei.api.registration.IAdvancedRegistration;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Optional;

/**
 * JEI 配方页的 Recursive Craft 按钮（0.36）。
 *
 * <p>按钮由 JEI 的 recipe button factory 注入到每一条配方上，点击后取该配方的
 * 第一个物品产物，走与 RS 网格相同的合成树请求流程。JEI 是 compileOnly 依赖，
 * 未安装 JEI 时这个 plugin 类不会被加载。</p>
 */
@JeiPlugin
public final class JeiRecipeBridge implements IModPlugin {

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "jei_recipe_bridge");
    }

    @Override
    public void registerAdvanced(IAdvancedRegistration registration) {
        IGuiHelper helper = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeButtonFactory(new IRecipeButtonControllerFactory() {
            @Override
            public <T> IIconButtonController createButtonController(IRecipeLayoutDrawable<T> layout) {
                return new CraftButton(layout, helper);
            }
        });
    }

    private static final class CraftButton implements IIconButtonController {
        private final IRecipeLayoutDrawable<?> layout;
        private final IGuiHelper helper;

        private CraftButton(IRecipeLayoutDrawable<?> layout, IGuiHelper helper) {
            this.layout = layout;
            this.helper = helper;
        }

        @Override
        public void initState(IButtonState state) {
            state.setIcon(helper.createDrawableItemStack(new ItemStack(Items.CRAFTING_TABLE)));
            state.setActive(true);
        }

        @Override
        public boolean onPress(IJeiUserInput input) {
            if (input != null && input.isSimulate()) return false;
            Optional<ItemStack> output = layout.getRecipeSlotsView()
                    .getSlotViews(RecipeIngredientRole.OUTPUT)
                    .stream()
                    .map(IRecipeSlotView::getDisplayedItemStack)
                    .flatMap(Optional::stream)
                    .filter(stack -> !stack.isEmpty())
                    .findFirst();
            if (output.isEmpty()) return false;

            ClientTreeHook.reset();
            ClientTreeHook.beginRequest();
            PacketDistributor.sendToServer(new RequestCraftTreePayload(output.get().copy(), 1));
            return true;
        }

        @Override
        public void getTooltips(ITooltipBuilder tooltip) {
            tooltip.add(Component.literal("Recursive Craft").withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal("从这条配方生成递归合成树"));
            tooltip.add(Component.literal("点击后直接在模组界面查看材料缺口"));
        }
    }
}
