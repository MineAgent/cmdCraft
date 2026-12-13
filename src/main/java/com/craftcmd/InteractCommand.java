/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Builds the {@code interact} command: list nearby right-clickable blocks and entities, then
 * right-click a selected one.
 *
 * <p>The list is produced by {@link InteractScan}; the scan is generic (any block or entity whose
 * class handles a vanilla right click) instead of a fixed set of block types. The scan radius is an
 * argument with a default of 15 and a maximum of 48 blocks.</p>
 *
 * <p>The interaction itself uses the vanilla crosshair pick: after turning the view towards the
 * target it calls {@link LocalPlayer#raycastHitResult(float, Entity)} — the same method
 * {@code Minecraft#pick} uses — and only proceeds when the picked block or entity is the requested
 * target. That makes reach, line of sight and "an entity is in front of the block" behave exactly
 * like a manual right click. The picked hit result is then handed to
 * {@code MultiPlayerGameMode#useItemOn} / {@code #interact}, i.e. ordinary client packets.</p>
 *
 * <p>Interaction is a single-tick action, so it is not a {@link Jobs} task. A container or trading
 * screen is opened by the server asynchronously; the command reports the click and does not wait for
 * the screen. A later server rejection is not awaited, just like {@code place}.</p>
 */
public final class InteractCommand {
	private static final int MIN_COORDINATE = -30_000_000;
	private static final int MAX_COORDINATE = 30_000_000;
	private static final int MAX_INDEX = 4096;

	/**
	 * Radius used by {@code interact <index>}: the radius of the most recent list request, so a
	 * caller can do {@code interact list 48} followed by {@code interact 7}. Commands run on the
	 * client thread, so a plain field is enough.
	 */
	private static int lastRadius = InteractScan.DEFAULT_RADIUS;

	private InteractCommand() {
	}

	/** @return the {@code interact} node, registered at the dispatcher root */
	public static LiteralArgumentBuilder<OpCommandSource> command() {
		return LiteralArgumentBuilder.<OpCommandSource>literal("interact")
				.executes(context -> list(context, InteractScan.DEFAULT_RADIUS))
				.then(LiteralArgumentBuilder.<OpCommandSource>literal("list")
						.executes(context -> list(context, InteractScan.DEFAULT_RADIUS))
						.then(RequiredArgumentBuilder
								.<OpCommandSource, Integer>argument("radius",
										IntegerArgumentType.integer(1, InteractScan.MAX_RADIUS))
								.executes(context -> list(context,
										IntegerArgumentType.getInteger(context, "radius")))))
				.then(RequiredArgumentBuilder
						.<OpCommandSource, Integer>argument("index",
								IntegerArgumentType.integer(1, MAX_INDEX))
						.executes(InteractCommand::useIndex))
				.then(LiteralArgumentBuilder.<OpCommandSource>literal("block")
						.then(coordinates(InteractCommand::useBlock)))
				.then(LiteralArgumentBuilder.<OpCommandSource>literal("entity")
						.then(RequiredArgumentBuilder
								.<OpCommandSource, Integer>argument("id",
										IntegerArgumentType.integer(1, Integer.MAX_VALUE))
								.executes(InteractCommand::useEntity)));
	}

	/** {@code x y z} argument chain shared by the coordinate based command. */
	private static RequiredArgumentBuilder<OpCommandSource, Integer> coordinates(CoordinateAction action) {
		return RequiredArgumentBuilder
				.<OpCommandSource, Integer>argument("x",
						IntegerArgumentType.integer(MIN_COORDINATE, MAX_COORDINATE))
				.then(RequiredArgumentBuilder
						.<OpCommandSource, Integer>argument("y",
								IntegerArgumentType.integer(MIN_COORDINATE, MAX_COORDINATE))
						.then(RequiredArgumentBuilder
								.<OpCommandSource, Integer>argument("z",
										IntegerArgumentType.integer(MIN_COORDINATE, MAX_COORDINATE))
								.executes(action::run)));
	}

	// ------------------------------------------------------------------
	// interact / interact list [radius]
	// ------------------------------------------------------------------

	private static int list(CommandContext<OpCommandSource> context, int radius) {
		OpCommandSource source = context.getSource();
		Minecraft client = Minecraft.getInstance();

		if (!ready(source, client)) {
			return 0;
		}

		lastRadius = radius;
		List<InteractTarget> targets = InteractScan.near(client, radius);
		StringBuilder text = new StringBuilder();
		text.append(Component.translatable("craftcmd.interact.list.header", radius, targets.size())
				.getString());

		if (targets.isEmpty()) {
			text.append('\n').append(Component
					.translatable("craftcmd.interact.list.empty", radius).getString());
		} else {
			int shown = Math.min(targets.size(), InteractScan.LIST_LIMIT);

			for (int i = 0; i < shown; i++) {
				InteractTarget target = targets.get(i);
				text.append('\n').append(Component.translatable("craftcmd.interact.entry",
						i + 1, target.kind().id(), target.display(),
						target.pos().getX(), target.pos().getY(), target.pos().getZ(),
						InteractScan.formatDistance(target.distance())).getString());
			}

			if (targets.size() > shown) {
				text.append('\n').append(Component.translatable("craftcmd.interact.list.truncated",
						shown, targets.size()).getString());
			}
		}

		source.sendFeedback(Component.literal(text.toString()));
		return targets.size();
	}

	// ------------------------------------------------------------------
	// interact <index>
	// ------------------------------------------------------------------

	private static int useIndex(CommandContext<OpCommandSource> context) {
		OpCommandSource source = context.getSource();
		Minecraft client = Minecraft.getInstance();

		if (!ready(source, client)) {
			return 0;
		}

		int index = IntegerArgumentType.getInteger(context, "index");
		List<InteractTarget> targets = InteractScan.near(client, lastRadius);

		if (index > targets.size()) {
			source.sendError(Component.translatable("craftcmd.interact.error.index",
					index, lastRadius, targets.size()));
			return 0;
		}

		return perform(source, client, targets.get(index - 1));
	}

	// ------------------------------------------------------------------
	// interact block <x> <y> <z>
	// ------------------------------------------------------------------

	private static int useBlock(CommandContext<OpCommandSource> context) {
		OpCommandSource source = context.getSource();
		Minecraft client = Minecraft.getInstance();

		if (!ready(source, client)) {
			return 0;
		}

		int x = IntegerArgumentType.getInteger(context, "x");
		int y = IntegerArgumentType.getInteger(context, "y");
		int z = IntegerArgumentType.getInteger(context, "z");
		InteractTarget target = InteractScan.blockAt(client, new BlockPos(x, y, z));

		if (target == null) {
			source.sendError(Component.translatable("craftcmd.interact.error.not_interactive",
					x, y, z));
			return 0;
		}

		return perform(source, client, target);
	}

	// ------------------------------------------------------------------
	// interact entity <id>
	// ------------------------------------------------------------------

	private static int useEntity(CommandContext<OpCommandSource> context) {
		OpCommandSource source = context.getSource();
		Minecraft client = Minecraft.getInstance();

		if (!ready(source, client)) {
			return 0;
		}

		int id = IntegerArgumentType.getInteger(context, "id");
		InteractTarget target = InteractScan.entityById(client, id);

		if (target == null) {
			source.sendError(Component.translatable("craftcmd.interact.error.entity_not_found",
					id));
			return 0;
		}

		return perform(source, client, target);
	}

	// ------------------------------------------------------------------
	// shared interaction
	// ------------------------------------------------------------------

	private static int perform(OpCommandSource source, Minecraft client, InteractTarget target) {
		if (Jobs.isBusy()) {
			source.sendError(Component.translatable("craftcmd.error.busy_job"));
			return 0;
		}

		if (client.player == null || client.level == null || client.gameMode == null) {
			source.sendError(Component.translatable("craftcmd.error.not_ready"));
			return 0;
		}

		LocalPlayer player = client.player;

		if (player.isSpectator()) {
			source.sendError(Component.translatable("craftcmd.error.spectator"));
			return 0;
		}

		if (client.gui.screen() != null) {
			source.sendError(Component.translatable("craftcmd.interact.error.screen"));
			return 0;
		}

		if (player.isSecondaryUseActive()) {
			source.sendError(Component.translatable("craftcmd.interact.error.sneaking"));
			return 0;
		}

		if (player.isUsingItem()) {
			source.sendError(Component.translatable("craftcmd.interact.error.using"));
			return 0;
		}

		return target.kind() == InteractTarget.Kind.BLOCK
				? performBlock(source, client, player, target)
				: performEntity(source, client, player, target);
	}

	private static int performBlock(OpCommandSource source, Minecraft client, LocalPlayer player,
			InteractTarget target) {
		BlockPos pos = target.pos();
		BlockState state = client.level.getBlockState(pos);

		if (state.isAir() || !RightClickable.block(state.getBlock())) {
			return notInteractive(source, pos);
		}

		if (!player.isWithinBlockInteractionRange(pos, 1.0D)) {
			return outOfRange(source, player, target, player.blockInteractionRange());
		}

		HitResult hit = aimAndPick(client, player, target, state);

		if (!(hit instanceof BlockHitResult blockHit)
				|| blockHit.getType() != HitResult.Type.BLOCK
				|| !blockHit.getBlockPos().equals(pos)) {
			source.sendError(Component.translatable("craftcmd.interact.error.pick",
					target.display()));
			return 0;
		}

		InteractionResult result = client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
				blockHit);
		return finish(source, player, target, result);
	}

	private static int performEntity(OpCommandSource source, Minecraft client, LocalPlayer player,
			InteractTarget target) {
		Entity entity = target.entity();

		if (entity == null || entity.isRemoved() || !entity.isAlive()
				|| !RightClickable.entity(entity)) {
			source.sendError(Component.translatable("craftcmd.interact.error.entity_not_found",
					entity == null ? "?" : entity.getId()));
			return 0;
		}

		if (!player.isWithinEntityInteractionRange(entity, 1.0D)) {
			return outOfRange(source, player, target, player.entityInteractionRange());
		}

		HitResult hit = aimAndPick(client, player, target, null);

		if (!(hit instanceof EntityHitResult entityHit) || entityHit.getEntity() != entity) {
			source.sendError(Component.translatable("craftcmd.interact.error.pick",
					target.display()));
			return 0;
		}

		InteractionResult result = client.gameMode.interact(player, entity, entityHit,
				InteractionHand.MAIN_HAND);
		return finish(source, player, target, result);
	}

	/**
	 * Turns the player towards the target and asks the vanilla view-ray pick what the crosshair hits.
	 * The first aim point is the target center; when that does not hit the target, the closest point
	 * on the block shape / entity box is tried as well. The caller still compares the returned hit
	 * with the requested target, so an obstruction is reported rather than clicked through.
	 */
	private static HitResult aimAndPick(Minecraft client, LocalPlayer player, InteractTarget target,
			BlockState state) {
		List<Vec3> aims = new ArrayList<>(2);
		aims.add(target.center());
		Vec3 eye = player.getEyePosition();

		if (state != null) {
			VoxelShape shape = state.getShape(client.level, target.pos()).move(target.pos());
			shape.closestPointTo(eye).ifPresent(aims::add);
		} else if (target.entity() != null) {
			aims.add(nearestPoint(target.entity().getBoundingBox(), eye));
		}

		HitResult last = null;

		for (Vec3 aim : aims) {
			lookAt(player, aim);
			last = player.raycastHitResult(1.0F, player);

			if (matches(last, target)) {
				return last;
			}
		}

		return last == null ? player.raycastHitResult(1.0F, player) : last;
	}

	private static boolean matches(HitResult hit, InteractTarget target) {
		if (target.kind() == InteractTarget.Kind.BLOCK) {
			return hit instanceof BlockHitResult blockHit
					&& blockHit.getType() == HitResult.Type.BLOCK
					&& blockHit.getBlockPos().equals(target.pos());
		}

		return hit instanceof EntityHitResult entityHit && entityHit.getEntity() == target.entity();
	}

	/** Vanilla mouse-look math, also writing the previous rotation so the turn is immediate. */
	private static void lookAt(LocalPlayer player, Vec3 aim) {
		Vec3 eye = player.getEyePosition();
		double dx = aim.x - eye.x;
		double dy = aim.y - eye.y;
		double dz = aim.z - eye.z;
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
		player.setYRot(yaw);
		player.yRotO = yaw;
		player.setXRot(pitch);
		player.xRotO = pitch;
	}

	/** Closest point inside {@code box} to {@code point}; used as the fallback entity aim point. */
	private static Vec3 nearestPoint(AABB box, Vec3 point) {
		return new Vec3(
				Math.min(Math.max(point.x, box.minX), box.maxX),
				Math.min(Math.max(point.y, box.minY), box.maxY),
				Math.min(Math.max(point.z, box.minZ), box.maxZ));
	}

	private static int finish(OpCommandSource source, LocalPlayer player, InteractTarget target,
			InteractionResult result) {
		if (result instanceof InteractionResult.Success success) {
			if (success.swingSource() == InteractionResult.SwingSource.PREDICTED) {
				SwingAnimation animation = player.getMainHandItem().getInteractAnimation();
				player.swing(InteractionHand.MAIN_HAND, animation, false);
			}

			double distance = player.getEyePosition().distanceTo(target.center());
			source.sendFeedback(Component.translatable("craftcmd.interact.done", target.display(),
					target.pos().getX(), target.pos().getY(), target.pos().getZ(),
					InteractScan.formatDistance(distance)));
			CraftCmdMod.LOGGER.info("[craftcmd] interacted with {} at {} {} {}", target.display(),
					target.pos().getX(), target.pos().getY(), target.pos().getZ());
			return 1;
		}

		source.sendError(Component.translatable("craftcmd.interact.error.rejected",
				target.display()));
		return 0;
	}

	private static int outOfRange(OpCommandSource source, LocalPlayer player, InteractTarget target,
			double range) {
		double distance = player.getEyePosition().distanceTo(target.center());
		source.sendError(Component.translatable("craftcmd.interact.error.out_of_range",
				target.display(), target.pos().getX(), target.pos().getY(), target.pos().getZ(),
				InteractScan.formatDistance(distance), InteractScan.formatDistance(range)));
		return 0;
	}

	private static int notInteractive(OpCommandSource source, BlockPos pos) {
		source.sendError(Component.translatable("craftcmd.interact.error.not_interactive",
				pos.getX(), pos.getY(), pos.getZ()));
		return 0;
	}

	private static boolean ready(OpCommandSource source, Minecraft client) {
		if (client.player == null || client.level == null || client.gameMode == null) {
			source.sendError(Component.translatable("craftcmd.error.not_ready"));
			return false;
		}

		return true;
	}

	/** Adapts the shared coordinate argument chain to the command implementation. */
	@FunctionalInterface
	private interface CoordinateAction {
		int run(CommandContext<OpCommandSource> context);
	}
}
