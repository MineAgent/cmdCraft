/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Scans the client world for every block or entity that {@link RightClickable} considers
 * right-clickable.
 *
 * <p>The block scan walks the cube around the player's block position, rejects positions outside the
 * requested sphere before reading the block state, and then keeps only blocks with a vanilla
 * right-click handler. The entity scan uses the client entity index over a box around the player.
 * Both are measured from the player's eyes to the target center, which matches how the interaction
 * range checks work.</p>
 *
 * <p>Double chests, beds and doors are one logical target but several block positions; the list only
 * shows their main half. A direct coordinate interaction accepts any half.</p>
 */
public final class InteractScan {
	/** Default scan radius in blocks. */
	public static final int DEFAULT_RADIUS = 15;
	/** Hard upper bound for the radius argument. */
	public static final int MAX_RADIUS = 48;
	/** Maximum number of entries rendered by {@code interact list}; the scan itself is not capped. */
	public static final int LIST_LIMIT = 256;

	private InteractScan() {
	}

	/**
	 * All right-clickable targets within {@code radius} blocks of the player, nearest first.
	 *
	 * @param client the running client (player and level must be present)
	 * @param radius requested radius; clamped to {@code 1..MAX_RADIUS}
	 */
	public static List<InteractTarget> near(Minecraft client, int radius) {
		LocalPlayer player = client.player;
		ClientLevel level = client.level;

		if (player == null || level == null) {
			return List.of();
		}

		int scanRadius = Math.max(1, Math.min(MAX_RADIUS, radius));
		List<InteractTarget> targets = new ArrayList<>();
		Vec3 eye = player.getEyePosition();
		BlockPos center = player.blockPosition();
		BlockPos min = center.offset(-scanRadius, -scanRadius, -scanRadius);
		BlockPos max = center.offset(scanRadius, scanRadius, scanRadius);
		// A block's shape center can be up to half a block away from its block center, so use a
		// slightly larger early filter and apply the exact sphere test after reading the shape.
		double earlyLimit = (scanRadius + 1.0D) * (scanRadius + 1.0D);

		for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
			double blockDx = pos.getX() + 0.5D - eye.x;
			double blockDy = pos.getY() + 0.5D - eye.y;
			double blockDz = pos.getZ() + 0.5D - eye.z;

			if (blockDx * blockDx + blockDy * blockDy + blockDz * blockDz > earlyLimit) {
				continue;
			}

			BlockState state = level.getBlockState(pos);

			if (state.isAir() || !listedHalf(state) || !RightClickable.block(state.getBlock())) {
				continue;
			}

			BlockPos immutable = pos.immutable();
			Vec3 targetCenter = shapeCenter(state, level, immutable);
			double distance = eye.distanceTo(targetCenter);

			if (distance <= scanRadius) {
				targets.add(InteractTarget.block(immutable, targetCenter, distance, state));
			}
		}

		AABB box = player.getBoundingBox().inflate(scanRadius);

		for (Entity entity : level.getEntitiesOfClass(Entity.class, box, RightClickable::entity)) {
			Vec3 targetCenter = entity.getBoundingBox().getCenter();
			double distance = eye.distanceTo(targetCenter);

			if (distance <= scanRadius) {
				targets.add(InteractTarget.entity(entity, targetCenter, distance));
			}
		}

		targets.sort((left, right) -> {
			int compared = Double.compare(left.distance(), right.distance());

			if (compared != 0) {
				return compared;
			}

			compared = Integer.compare(left.kind().ordinal(), right.kind().ordinal());

			if (compared != 0) {
				return compared;
			}

			compared = left.pos().compareTo(right.pos());

			if (compared != 0) {
				return compared;
			}

			int leftId = left.entity() == null ? 0 : left.entity().getId();
			int rightId = right.entity() == null ? 0 : right.entity().getId();
			return Integer.compare(leftId, rightId);
		});

		return targets;
	}

	/**
	 * Resolves one right-clickable block at exactly {@code pos}, accepting either half of a double
	 * block. Does not apply a radius limit; the interaction range check decides whether it is usable.
	 *
	 * @return the target, or {@code null} when the position is not a right-clickable block
	 */
	public static InteractTarget blockAt(Minecraft client, BlockPos pos) {
		LocalPlayer player = client.player;
		ClientLevel level = client.level;

		if (player == null || level == null) {
			return null;
		}

		BlockState state = level.getBlockState(pos);

		if (state.isAir() || !RightClickable.block(state.getBlock())) {
			return null;
		}

		BlockPos immutable = pos.immutable();
		Vec3 targetCenter = shapeCenter(state, level, immutable);
		return InteractTarget.block(immutable, targetCenter,
				player.getEyePosition().distanceTo(targetCenter), state);
	}

	/**
	 * Resolves a loaded entity by its numeric id, when it is a right-clickable entity.
	 *
	 * @return the target, or {@code null} when the entity is absent or not right-clickable
	 */
	public static InteractTarget entityById(Minecraft client, int id) {
		LocalPlayer player = client.player;
		ClientLevel level = client.level;

		if (player == null || level == null) {
			return null;
		}

		Entity entity = level.getEntity(id);

		if (entity == null || !RightClickable.entity(entity)) {
			return null;
		}

		Vec3 targetCenter = entity.getBoundingBox().getCenter();
		return InteractTarget.entity(entity, targetCenter,
				player.getEyePosition().distanceTo(targetCenter));
	}

	/** Two-decimal distance used in list entries and messages. */
	public static String formatDistance(double distance) {
		return String.format(Locale.ROOT, "%.2f", distance);
	}

	/**
	 * The center of the block's outline shape. Vanilla picks blocks by their outline shape, so this
	 * is the natural aim point (and a better one than the block cube center for small blocks such as
	 * buttons or levers).
	 */
	private static Vec3 shapeCenter(BlockState state, ClientLevel level, BlockPos pos) {
		VoxelShape shape = state.getShape(level, pos);

		if (shape.isEmpty()) {
			return Vec3.atCenterOf(pos);
		}

		return shape.move(pos).bounds().getCenter();
	}

	/**
	 * Filters out the secondary half of a double block, so a double chest, a bed or a door appears
	 * once. A direct coordinate interaction does not use this filter and accepts either half.
	 */
	private static boolean listedHalf(BlockState state) {
		if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) == ChestType.RIGHT) {
			return false;
		}

		if (state.getBlock() instanceof BedBlock
				&& state.getValue(AbstractBedBlock.PART) == BedPart.FOOT) {
			return false;
		}

		return !(state.getBlock() instanceof DoorBlock)
				|| state.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER;
	}
}
