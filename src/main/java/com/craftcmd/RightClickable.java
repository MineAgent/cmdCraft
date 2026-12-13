/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Decides which blocks and entities handle a vanilla right click, so {@code interact} can list all
 * right-clickable targets and not just one hard coded set of block types.
 *
 * <p>There is no vanilla "is interactive" flag. The closest reliable signal is whether the concrete
 * class overrides one of the methods vanilla calls on a right click:</p>
 *
 * <ul>
 *   <li>blocks: {@code useWithoutItem} / {@code useItemOn};</li>
 *   <li>mobs: {@code mobInteract} (which {@code Mob#interact} delegates to) or a direct
 *       {@code interact} override;</li>
 *   <li>other entities: {@code interact}.</li>
 * </ul>
 *
 * <p>A method is only counted when it is declared below the base class
 * ({@link BlockBehaviour}/{@link Mob}/{@link Entity}), so the no-op defaults are not treated as
 * interaction. Results are cached per class because the scan can visit a large number of blocks and
 * entities. Pure item-triggered interactions (hoes tilling dirt, minecarts on rails, flint and steel
 * on TNT, ...) are not declared by the block class and are therefore not listed.</p>
 */
public final class RightClickable {
	private static final Map<Class<?>, Boolean> BLOCK_CACHE = new HashMap<>();
	private static final Map<Class<?>, Boolean> ENTITY_CACHE = new HashMap<>();

	private RightClickable() {
	}

	/** @return true when the block class itself handles the right-click (or opens a menu with it) */
	public static boolean block(Block block) {
		return BLOCK_CACHE.computeIfAbsent(block.getClass(), RightClickable::blockHandlesUse);
	}

	/**
	 * @return true when the entity is a plausible right-click target and its class handles the
	 *         interaction, i.e. it is not a player, spectator, dead, removed or unpickable
	 */
	public static boolean entity(Entity entity) {
		if (entity instanceof Player
				|| entity.isSpectator()
				|| !entity.isAlive()
				|| entity.isRemoved()
				|| !entity.isPickable()
				|| !entity.canInteractWithLevel()) {
			return false;
		}

		return ENTITY_CACHE.computeIfAbsent(entity.getClass(), RightClickable::entityHandlesUse);
	}

	private static boolean blockHandlesUse(Class<?> type) {
		return declaresBelow(type, BlockBehaviour.class, "useWithoutItem",
				BlockState.class, Level.class, BlockPos.class, Player.class, BlockHitResult.class)
				|| declaresBelow(type, BlockBehaviour.class, "useItemOn",
						ItemStack.class, BlockState.class, Level.class, BlockPos.class, Player.class,
						InteractionHand.class, BlockHitResult.class);
	}

	private static boolean entityHandlesUse(Class<?> type) {
		if (Mob.class.isAssignableFrom(type)) {
			// Mob#interact handles leashes/name tags and calls mobInteract, so either override means
			// the entity reacts to a right click. Stop at Mob itself: the default mobInteract no-op
			// must not make every zombie or skeleton look interactive.
			return declaresBelow(type, Mob.class, "mobInteract", Player.class, InteractionHand.class)
					|| declaresBelow(type, Mob.class, "interact", Player.class, InteractionHand.class,
							Vec3.class);
		}

		return declaresBelow(type, Entity.class, "interact", Player.class, InteractionHand.class,
				Vec3.class);
	}

	/**
	 * Walks the superclass chain from {@code type} up to (excluding) {@code stop} and reports whether
	 * any class declares {@code name} with exactly these parameter types. Uses
	 * {@link Class#getDeclaredMethod} because the vanilla interaction methods are protected.
	 */
	private static boolean declaresBelow(Class<?> type, Class<?> stop, String name, Class<?>... parameters) {
		for (Class<?> current = type; current != null && current != stop && current != Object.class;
				current = current.getSuperclass()) {
			try {
				current.getDeclaredMethod(name, parameters);
				return true;
			} catch (NoSuchMethodException ignored) {
				// keep walking
			} catch (SecurityException ignored) {
				// reflection is unavailable for this class; treat it as not interactive
				return false;
			}
		}

		return false;
	}
}
