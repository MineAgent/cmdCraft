/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Builds the {@code place} command: performs one vanilla right click with the block item in the main
 * hand at the block under the crosshair.
 *
 * <p>Before the click, {@link PlacementProbe} reproduces vanilla's placement checks so a rejection
 * names the real reason (occupied target, blocking entity, missing support, no space, world border,
 * build height, disabled block, cooldown, ...). The click itself goes through
 * {@code MultiPlayerGameMode#useItemOn}, exactly like the right mouse button; the server remains
 * authoritative and no server side mod is needed.</p>
 *
 * <p>After the click the 3×3×3 blocks around the validated target are compared with the snapshot
 * taken before it. A placement is reported only when one of those positions really turned into the
 * held block. That also catches the case where the click was consumed by an interactive block (a
 * chest, crafting table, ...) instead of placing anything, and restores the screen that was open
 * before the command.</p>
 *
 * <p>Placing is a single-tick action, so this is not a {@link Jobs} task: the response describes the
 * immediate client-side prediction, and a later server rollback is not awaited.</p>
 */
public final class PlaceCommand {
	/** Radius of the block-state snapshot compared around the validated target. */
	private static final int SNAPSHOT_RADIUS = 1;

	private PlaceCommand() {
	}

	/** @return the {@code place} node, registered at the dispatcher root */
	public static LiteralArgumentBuilder<OpCommandSource> command() {
		return LiteralArgumentBuilder.<OpCommandSource>literal("place").executes(PlaceCommand::place);
	}

	private static int place(CommandContext<OpCommandSource> context) {
		OpCommandSource source = context.getSource();
		Minecraft client = Minecraft.getInstance();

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

		ItemStack held = player.getMainHandItem();

		if (held.isEmpty()) {
			source.sendError(Component.translatable("craftcmd.place.error.empty_hand"));
			return 0;
		}

		if (!(held.getItem() instanceof BlockItem blockItem)) {
			source.sendError(Component.translatable("craftcmd.place.error.not_block", held.getHoverName()));
			return 0;
		}

		HitResult hit = client.hitResult;

		if (!(hit instanceof BlockHitResult blockHit) || blockHit.getType() != HitResult.Type.BLOCK) {
			source.sendError(Component.translatable("craftcmd.place.error.no_target"));
			return 0;
		}

		if (!player.isWithinBlockInteractionRange(blockHit.getBlockPos(), 1.0D)) {
			source.sendError(Component.translatable("craftcmd.place.error.out_of_range"));
			return 0;
		}

		PlacementProbe.Result probe = PlacementProbe.check(player, client.level, held, blockItem, blockHit);

		if (probe.failed()) {
			source.sendError(probe.error());
			return 0;
		}

		BlockPos target = probe.target();
		Map<BlockPos, BlockState> before = snapshot(client, target);
		Screen beforeScreen = client.gui.screen();

		InteractionResult result = client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, blockHit);

		if (ClientCompat.shouldSwing(result)) {
			ClientCompat.swingForUse(player);
		}

		BlockPos placed = findPlaced(client, before, blockItem.getBlock());

		if (placed != null) {
			source.sendFeedback(Component.translatable("craftcmd.place.done", blockItem.getBlock().getName(),
					placed.getX(), placed.getY(), placed.getZ()));
			CraftCmdMod.LOGGER.info("[craftcmd] placed {} at {} {} {}",
					BuiltInRegistries.BLOCK.getKey(blockItem.getBlock()),
					placed.getX(), placed.getY(), placed.getZ());
			return 1;
		}

		restoreScreen(client, beforeScreen);

		if (result instanceof InteractionResult.Success) {
			BlockState clicked = client.level.getBlockState(blockHit.getBlockPos());
			source.sendError(Component.translatable("craftcmd.place.error.interactive",
					clicked.getBlock().getName(), blockItem.getBlock().getName()));
			CraftCmdMod.LOGGER.warn("[craftcmd] place consumed by {} at {} {} {}",
					BuiltInRegistries.BLOCK.getKey(clicked.getBlock()),
					blockHit.getBlockPos().getX(), blockHit.getBlockPos().getY(),
					blockHit.getBlockPos().getZ());
		} else {
			source.sendError(Component.translatable("craftcmd.place.error.failed",
					blockItem.getBlock().getName()));
			CraftCmdMod.LOGGER.warn("[craftcmd] place failed at {} {} {}",
					target.getX(), target.getY(), target.getZ());
		}

		return 0;
	}

	/** Copies the block states around {@code target} before the click, so the result can be verified. */
	private static Map<BlockPos, BlockState> snapshot(Minecraft client, BlockPos target) {
		Map<BlockPos, BlockState> states = new LinkedHashMap<>();
		BlockPos min = target.offset(-SNAPSHOT_RADIUS, -SNAPSHOT_RADIUS, -SNAPSHOT_RADIUS);
		BlockPos max = target.offset(SNAPSHOT_RADIUS, SNAPSHOT_RADIUS, SNAPSHOT_RADIUS);

		for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
			BlockPos immutable = pos.immutable();
			states.put(immutable, client.level.getBlockState(immutable));
		}

		return states;
	}

	/** @return the first position that turned into {@code block}, or null when nothing was placed */
	private static BlockPos findPlaced(Minecraft client, Map<BlockPos, BlockState> before, Block block) {
		for (Map.Entry<BlockPos, BlockState> entry : before.entrySet()) {
			BlockState now = client.level.getBlockState(entry.getKey());

			if (now.getBlock() == block && now != entry.getValue()) {
				return entry.getKey();
			}
		}

		return null;
	}

	/**
	 * Closes a screen that the click opened (a chest, crafting table, ...). A {@code place} that did
	 * not place anything should not leave the player inside a GUI.
	 */
	private static void restoreScreen(Minecraft client, Screen before) {
		if (client.gui.screen() != before) {
			client.gui.setScreen(before);
		}
	}
}
