package com.slvniubi1.recursivecraft.integration.recipe;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Shared, reflection-only helpers for optional recipe adapters. */
final class RecipeReflection {
    private RecipeReflection() {}

    static Method method(Class<?> type, String name, Class<?>... params) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                Method method = current.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    static Object invoke(Object target, String name, Class<?>... params) {
        if (target == null) return null;
        Method method = method(target.getClass(), name, params);
        if (method == null) return null;
        try {
            return method.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    static Object invokeStatic(String className, String name, Class<?> parameterType, Object argument) {
        try {
            Class<?> type = Class.forName(className);
            Method method = type.getDeclaredMethod(name, parameterType);
            method.setAccessible(true);
            return method.invoke(null, argument);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    static Object field(Object target, String name) {
        if (target == null) return null;
        Class<?> current = target.getClass();
        while (current != null && current != Object.class) {
            try {
                java.lang.reflect.Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    static Object invokeWith(Object target, String name, Class<?> parameterType, Object argument) {
        if (target == null) return null;
        Method method = method(target.getClass(), name, parameterType);
        if (method == null) return null;
        try {
            return method.invoke(target, argument);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    static String typeId(Recipe<?> recipe) {
        if (recipe == null) return "";
        Object type = invoke(recipe, "getType");
        ResourceLocation id = type instanceof RecipeType<?> recipeType
                ? BuiltInRegistries.RECIPE_TYPE.getKey(recipeType) : null;
        return id == null ? "" : id.toString();
    }

    static String className(Object value) {
        return value == null ? "" : value.getClass().getName();
    }

    static List<Object> list(Object value) {
        if (value instanceof List<?> list) return new ArrayList<>(list);
        if (value instanceof Iterable<?> iterable) {
            List<Object> result = new ArrayList<>();
            for (Object item : iterable) result.add(item);
            return result;
        }
        return List.of();
    }

    static List<ItemStack> itemStacks(Object value) {
        List<ItemStack> stacks = new ArrayList<>();
        for (Object item : list(value)) {
            if (item instanceof ItemStack stack && !stack.isEmpty()) stacks.add(stack.copy());
        }
        return stacks;
    }

    static List<Ingredient> ingredients(Object value) {
        List<Ingredient> ingredients = new ArrayList<>();
        for (Object item : list(value)) {
            if (item instanceof Ingredient ingredient && !ingredient.isEmpty()) {
                ingredients.add(ingredient);
            }
        }
        return ingredients;
    }

    static Ingredient alternatives(List<ItemStack> stacks) {
        List<ItemStack> clean = new ArrayList<>();
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty()) clean.add(stack.copyWithCount(1));
        }
        if (clean.isEmpty()) return Ingredient.EMPTY;
        return Ingredient.of(clean.toArray(ItemStack[]::new));
    }

    static ItemStack firstItemStack(Object value) {
        for (Object item : list(value)) {
            if (item instanceof ItemStack stack && !stack.isEmpty()) return stack.copy();
        }
        return ItemStack.EMPTY;
    }

    static int boundedCount(Object value, int fallback) {
        int count = value instanceof Number number ? number.intValue() : fallback;
        return Math.max(1, Math.min(64, count));
    }
}
