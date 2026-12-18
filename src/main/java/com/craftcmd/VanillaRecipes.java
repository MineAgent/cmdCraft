/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;

/**
 * Vanilla shaped/shapeless recipes bundled with the mod.
 *
 * <p>The client recipe book only knows recipes the player has unlocked, so {@code craft} used to
 * require the recipe to be unlocked before it could even work out the ingredients. The bundled
 * table (one {@code assets/craftcmd/vanilla_recipes-<version>.json} per supported Minecraft
 * version, generated from that version's vanilla data by {@code tools/generate_vanilla_recipes.py})
 * provides a fallback that works without any recipe book entry. Only the table for the running
 * version is used: 26.3 added recipes for items and blocks that 26.2 does not have. Item tags are
 * resolved against the item registry of the current connection, so tag changes made by the
 * server/datapacks are respected.</p>
 */
public final class VanillaRecipes {
	private static final String RESOURCE_PREFIX = "/assets/craftcmd/vanilla_recipes-";
	private static final String RESOURCE_SUFFIX = ".json";
	private static final Constructor<?> TAG_DISPLAY_CONSTRUCTOR;
	private static final boolean TAG_DISPLAY_TAKES_HOLDER_SET;

	static {
		Constructor<?> found = null;
		boolean holderSet = false;

		try {
			// 26.3 changed the tag display's ingredient from a TagKey to the resolved HolderSet.
			found = SlotDisplay.TagSlotDisplay.class.getConstructor(HolderSet.class);
			holderSet = true;
		} catch (NoSuchMethodException first) {
			try {
				found = SlotDisplay.TagSlotDisplay.class.getConstructor(TagKey.class);
			} catch (NoSuchMethodException second) {
				CraftCmdMod.LOGGER.warn("[craftcmd] unsupported TagSlotDisplay constructor; bundled tag recipes disabled");
			}
		}

		TAG_DISPLAY_CONSTRUCTOR = found;
		TAG_DISPLAY_TAKES_HOLDER_SET = holderSet;
	}

	private static volatile Map<Identifier, List<Definition>> byResult;

	private VanillaRecipes() {
	}

	/** One recipe from the bundled table. Shaped grids are stored row-major, width * height entries. */
	private record Definition(String id, boolean shaped, int width, int height,
			List<List<IngredientRef>> ingredients, Identifier result, int count) {
	}

	private record IngredientRef(boolean tag, Identifier id) {
	}

	/**
	 * Returns the bundled recipes that produce {@code itemId}, converted to game displays using the
	 * current connection's item registry (for tags) and built-in item registry (for items). Recipes
	 * whose ingredients cannot be resolved on this connection are skipped.
	 */
	public static List<RecipeDisplay> displaysFor(Identifier itemId, RegistryAccess registries) {
		List<Definition> definitions = definitions().get(itemId);

		if (definitions == null || definitions.isEmpty()) {
			return List.of();
		}

		Registry<Item> items;

		try {
			items = registries.lookupOrThrow(Registries.ITEM);
		} catch (RuntimeException exception) {
			CraftCmdMod.LOGGER.warn("[craftcmd] could not access the item registry for bundled recipes", exception);
			return List.of();
		}

		List<RecipeDisplay> displays = new ArrayList<>(definitions.size());

		for (Definition definition : definitions) {
			RecipeDisplay display = toDisplay(definition, items);

			if (display != null) {
				displays.add(display);
			}
		}

		return displays;
	}

	private static RecipeDisplay toDisplay(Definition definition, Registry<Item> items) {
		Item result = BuiltInRegistries.ITEM.getOptional(definition.result()).orElse(null);

		if (result == null) {
			return null;
		}

		SlotDisplay resultDisplay = new SlotDisplay.ItemStackSlotDisplay(
				new ItemStackTemplate(result, definition.count()));
		SlotDisplay station = new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE);

		if (definition.shaped()) {
			List<SlotDisplay> grid = new ArrayList<>(definition.width() * definition.height());

			for (List<IngredientRef> cell : definition.ingredients()) {
				if (cell.isEmpty()) {
					grid.add(SlotDisplay.Empty.INSTANCE);
					continue;
				}

				SlotDisplay ingredient = ingredientDisplay(cell, items);

				if (ingredient == null) {
					return null;
				}

				grid.add(ingredient);
			}

			return new ShapedCraftingRecipeDisplay(definition.width(), definition.height(), grid, resultDisplay,
					station);
		}

		List<SlotDisplay> ingredients = new ArrayList<>(definition.ingredients().size());

		for (List<IngredientRef> cell : definition.ingredients()) {
			SlotDisplay ingredient = ingredientDisplay(cell, items);

			if (ingredient == null) {
				return null;
			}

			ingredients.add(ingredient);
		}

		return new ShapelessCraftingRecipeDisplay(ingredients, resultDisplay, station);
	}

	private static SlotDisplay ingredientDisplay(List<IngredientRef> refs, Registry<Item> items) {
		List<SlotDisplay> choices = new ArrayList<>(refs.size());

		for (IngredientRef ref : refs) {
			SlotDisplay choice = ref.tag() ? tagDisplay(ref.id(), items) : itemDisplay(ref.id());

			if (choice != null) {
				choices.add(choice);
			}
		}

		if (choices.isEmpty()) {
			return null;
		}

		return choices.size() == 1 ? choices.get(0) : new SlotDisplay.Composite(choices);
	}

	private static SlotDisplay itemDisplay(Identifier id) {
		Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
		return item == null ? null : new SlotDisplay.ItemSlotDisplay(item);
	}

	private static SlotDisplay tagDisplay(Identifier id, Registry<Item> items) {
		TagKey<Item> key = TagKey.create(Registries.ITEM, id);
		Optional<HolderSet.Named<Item>> tag = items.getTags().filter(named -> named.key().equals(key)).findFirst();

		if (tag.isEmpty() || !tag.get().isBound() || tag.get().size() == 0) {
			return null;
		}

		if (TAG_DISPLAY_CONSTRUCTOR == null) {
			return null;
		}

		try {
			Object ingredient = TAG_DISPLAY_TAKES_HOLDER_SET ? tag.get() : key;
			return (SlotDisplay) TAG_DISPLAY_CONSTRUCTOR.newInstance(ingredient);
		} catch (ReflectiveOperationException | RuntimeException exception) {
			CraftCmdMod.LOGGER.warn("[craftcmd] could not build a tag ingredient for {}", id, exception);
			return null;
		}
	}

	private static Map<Identifier, List<Definition>> definitions() {
		Map<Identifier, List<Definition>> loaded = byResult;

		if (loaded != null) {
			return loaded;
		}

		synchronized (VanillaRecipes.class) {
			loaded = byResult;

			if (loaded == null) {
				loaded = load();
				byResult = loaded;
			}
		}

		return loaded;
	}

	private static Map<Identifier, List<Definition>> load() {
		Map<Identifier, List<Definition>> result = new HashMap<>();
		String version = SharedConstants.getCurrentVersion().name();
		String resource = RESOURCE_PREFIX + version + RESOURCE_SUFFIX;

		if (!version.equals("26.2") && !version.equals("26.3")) {
			CraftCmdMod.LOGGER.info(
					"[craftcmd] no bundled vanilla recipe table for Minecraft {}; using the recipe book only",
					version);
			return Map.of();
		}

		try (InputStream stream = VanillaRecipes.class.getResourceAsStream(resource)) {
			if (stream == null) {
				CraftCmdMod.LOGGER.warn("[craftcmd] bundled vanilla recipe table is missing: {}", resource);
				return Map.of();
			}

			JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
					.getAsJsonObject();
			JsonArray recipes = root.getAsJsonArray("recipes");
			int loaded = 0;
			int rejected = 0;

			for (JsonElement element : recipes) {
				try {
					Definition definition = parseDefinition(element.getAsJsonObject());

					if (definition == null) {
						rejected++;
						continue;
					}

					result.computeIfAbsent(definition.result(), ignored -> new ArrayList<>()).add(definition);
					loaded++;
				} catch (RuntimeException exception) {
					rejected++;
				}
			}

			CraftCmdMod.LOGGER.info("[craftcmd] loaded {} bundled vanilla recipes for Minecraft {} ({} rejected)",
					loaded, root.has("minecraft") ? root.get("minecraft").getAsString() : "unknown", rejected);
		} catch (Exception exception) {
			CraftCmdMod.LOGGER.warn("[craftcmd] could not load the bundled vanilla recipe table", exception);
			return Map.of();
		}

		return Map.copyOf(result);
	}

	private static Definition parseDefinition(JsonObject object) {
		String id = object.get("id").getAsString();
		String type = object.get("type").getAsString();
		Identifier result = Identifier.tryParse(object.get("result").getAsString());
		int count = object.has("count") ? object.get("count").getAsInt() : 1;

		if (result == null || count < 1) {
			return null;
		}

		if ("shaped".equals(type)) {
			JsonArray pattern = object.getAsJsonArray("pattern");
			JsonObject key = object.getAsJsonObject("key");

			if (pattern == null || pattern.isEmpty() || key == null) {
				return null;
			}

			int height = pattern.size();
			int width = pattern.get(0).getAsString().length();

			if (width == 0) {
				return null;
			}

			List<List<IngredientRef>> grid = new ArrayList<>(width * height);

			for (int y = 0; y < height; y++) {
				String row = pattern.get(y).getAsString();

				if (row.length() != width) {
					return null;
				}

				for (int x = 0; x < width; x++) {
					char symbol = row.charAt(x);

					if (symbol == ' ') {
						grid.add(List.of());
						continue;
					}

					JsonElement value = key.get(String.valueOf(symbol));

					if (value == null) {
						return null;
					}

					List<IngredientRef> cell = parseIngredient(value);

					if (cell == null) {
						return null;
					}

					grid.add(cell);
				}
			}

			return new Definition(id, true, width, height, List.copyOf(grid), result, count);
		}

		if ("shapeless".equals(type)) {
			JsonArray ingredients = object.getAsJsonArray("ingredients");

			if (ingredients == null || ingredients.isEmpty()) {
				return null;
			}

			List<List<IngredientRef>> cells = new ArrayList<>(ingredients.size());

			for (JsonElement value : ingredients) {
				List<IngredientRef> cell = parseIngredient(value);

				if (cell == null) {
					return null;
				}

				cells.add(cell);
			}

			return new Definition(id, false, 0, 0, List.copyOf(cells), result, count);
		}

		return null;
	}

	private static List<IngredientRef> parseIngredient(JsonElement value) {
		if (!value.isJsonArray()) {
			return null;
		}

		JsonArray choices = value.getAsJsonArray();
		List<IngredientRef> refs = new ArrayList<>(choices.size());

		for (JsonElement choice : choices) {
			if (!choice.isJsonPrimitive() || !choice.getAsJsonPrimitive().isString()) {
				return null;
			}

			String text = choice.getAsString();
			boolean tag = text.startsWith("#");
			Identifier id = Identifier.tryParse(tag ? text.substring(1) : text);

			if (id == null) {
				return null;
			}

			refs.add(new IngredientRef(tag, id));
		}

		return refs.isEmpty() ? null : List.copyOf(refs);
	}
}
