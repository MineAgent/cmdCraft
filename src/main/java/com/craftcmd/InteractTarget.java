/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * One right-clickable target found by {@link InteractScan}: either a block position or a live entity.
 *
 * <p>The position is always the integer block position the user sees in the list (for an entity that
 * is its bounding box position, i.e. the block it currently stands in). The distance is the straight
 * line from the player's eyes to {@link #center()}, the block shape center or the entity bounding box
 * center.</p>
 *
 * @param kind     block or entity
 * @param pos      integer block position (entity: its current block position)
 * @param entity   the entity for {@link Kind#ENTITY}, otherwise {@code null}
 * @param center   aiming point used for distance and for turning the view
 * @param distance eye-to-center distance in blocks
 * @param display  stable, human readable id shown in the list (registry name, entity id, villager
 *                 profession/level)
 */
public record InteractTarget(Kind kind, BlockPos pos, Entity entity, Vec3 center, double distance,
		String display) {
	/** The two kinds of targets; the ids are also the first token of a list entry. */
	public enum Kind {
		BLOCK("block"),
		ENTITY("entity");

		private final String id;

		Kind(String id) {
			this.id = id;
		}

		public String id() {
			return this.id;
		}
	}

	public static InteractTarget block(BlockPos pos, Vec3 center, double distance, BlockState state) {
		String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
		return new InteractTarget(Kind.BLOCK, pos.immutable(), null, center, distance, id);
	}

	public static InteractTarget entity(Entity entity, Vec3 center, double distance) {
		StringBuilder display = new StringBuilder();
		display.append(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));

		if (entity instanceof Villager villager) {
			String profession = villager.getVillagerData().profession().unwrapKey()
					.map(key -> key.identifier().getPath())
					.orElse("none");
			display.append('[').append(profession).append(',')
					.append(villager.getVillagerData().level()).append(']');
		}

		display.append(" id=").append(entity.getId());
		return new InteractTarget(Kind.ENTITY, entity.blockPosition(), entity, center, distance,
				display.toString());
	}
}
