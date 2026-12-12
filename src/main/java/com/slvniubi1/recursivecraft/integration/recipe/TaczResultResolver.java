package com.slvniubi1.recursivecraft.integration.recipe;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Resolves TACZ result ids into the actual ItemStack data components.
 *
 * <p>TACZ guns, ammo and attachments share a small set of item ids; the visual
 * variant and slot sprite come from a gun/ammo/attachment id stored in the
 * stack's custom data. Some recipe results expose only the generic ItemStack,
 * so this resolver reads the original recipe result id and writes it through
 * TACZ's own public API.</p>
 */
final class TaczResultResolver {

    private static final String IGUN = "com.tacz.guns.api.item.IGun";
    private static final String IAMMO = "com.tacz.guns.api.item.IAmmo";
    private static final String IATTACHMENT = "com.tacz.guns.api.item.IAttachment";

    private TaczResultResolver() {}

    static ItemStack resolve(Object recipe, HolderLookup.Provider registries,
                             ResourceLocation recipeId) {
        Object resultObject = RecipeReflection.invoke(recipe, "getResult");
        if (resultObject != null) {
            // TACZ may leave the result object pending until its reload hook runs.
            RecipeReflection.invokeWith(resultObject, "init",
                    HolderLookup.Provider.class, registries);
            ItemStack product = stack(RecipeReflection.invoke(resultObject, "getResult"));
            if (!product.isEmpty()) {
                return applyId(product, resultObject, recipeId);
            }
        }

        ItemStack product = stack(RecipeReflection.invoke(recipe, "getOutput"));
        if (product.isEmpty()) {
            product = stack(RecipeReflection.invokeWith(recipe, "getResultItem",
                    HolderLookup.Provider.class, registries));
        }
        if (product.isEmpty()) return ItemStack.EMPTY;
        return applyId(product, resultObject, recipeId);
    }

    private static ItemStack applyId(ItemStack product, Object resultObject,
                                     ResourceLocation recipeId) {
        ResourceLocation existing = currentId(product);
        if (existing != null) return product;
        ResourceLocation id = rawId(resultObject);
        if (id == null) id = fallbackId(recipeId);
        if (id == null) return product;
        applyId(product, id);
        return product;
    }

    private static ResourceLocation rawId(Object resultObject) {
        if (resultObject == null) return null;
        Object raw = RecipeReflection.field(resultObject, "raw");
        if (raw == null) return null;
        Object id = RecipeReflection.field(raw, "id");
        if (id instanceof ResourceLocation location) return location;
        if (id instanceof String text) return ResourceLocation.tryParse(text);
        return null;
    }

    private static ResourceLocation currentId(ItemStack product) {
        ResourceLocation id = idFromApi(product, IGUN, "getGunId");
        if (id != null) return id;
        id = idFromApi(product, IAMMO, "getAmmoId");
        if (id != null) return id;
        return idFromApi(product, IATTACHMENT, "getAttachmentId");
    }

    private static ResourceLocation idFromApi(ItemStack product, String className, String method) {
        Object api = RecipeReflection.invokeStatic(className, "get" + className.substring(
                className.lastIndexOf('.') + 1) + "OrNull", ItemStack.class, product);
        if (api == null) return null;
        Object value = RecipeReflection.invoke(api, method);
        if (value instanceof ResourceLocation location && !location.getPath().isEmpty()) {
            return location;
        }
        return null;
    }

    private static void applyId(ItemStack product, ResourceLocation id) {
        Object api = RecipeReflection.invokeStatic(IGUN, "getIGunOrNull", ItemStack.class, product);
        if (api != null) {
            RecipeReflection.invokeWith(api, "setGunId", ResourceLocation.class, id);
            return;
        }
        api = RecipeReflection.invokeStatic(IAMMO, "getIAmmoOrNull", ItemStack.class, product);
        if (api != null) {
            RecipeReflection.invokeWith(api, "setAmmoId", ResourceLocation.class, id);
            return;
        }
        api = RecipeReflection.invokeStatic(IATTACHMENT, "getIAttachmentOrNull",
                ItemStack.class, product);
        if (api != null) {
            RecipeReflection.invokeWith(api, "setAttachmentId", ResourceLocation.class, id);
        }
    }

    /**
     * TACZ recipe ids commonly mirror the result path:
     * {@code tacz:gun/ak47}, {@code tacz:ammo/762x25}, {@code tacz:attachment/scope}.
     * Only these known prefixes are stripped; unknown paths are left alone.
     */
    static ResourceLocation fallbackId(ResourceLocation recipeId) {
        if (recipeId == null) return null;
        String path = recipeId.getPath();
        String stripped = null;
        for (String prefix : new String[]{"gun/", "ammo/", "attachment/"}) {
            if (path.startsWith(prefix)) {
                stripped = path.substring(prefix.length());
                break;
            }
        }
        if (stripped == null || stripped.isBlank()) return null;
        try {
            return ResourceLocation.fromNamespaceAndPath(recipeId.getNamespace(), stripped);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static boolean selfTest() {
        ResourceLocation gun = fallbackId(ResourceLocation.parse("tacz:gun/ak47"));
        ResourceLocation ammo = fallbackId(ResourceLocation.parse("tacz:ammo/762x25"));
        ResourceLocation attachment = fallbackId(ResourceLocation.parse("tacz:attachment/scope"));
        ResourceLocation unrelated = fallbackId(ResourceLocation.parse("tacz:misc/thing"));
        return gun != null && "tacz:ak47".equals(gun.toString())
                && ammo != null && "tacz:762x25".equals(ammo.toString())
                && attachment != null && "tacz:scope".equals(attachment.toString())
                && unrelated == null;
    }

    private static ItemStack stack(Object value) {
        return value instanceof ItemStack stack ? stack.copy() : ItemStack.EMPTY;
    }
}
