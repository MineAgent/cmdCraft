/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Copyright (C) 2026 MineAgent
 */

package com.craftcmd;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;

/**
 * Calls the hand-swing APIs that changed between Minecraft 26.2 and 26.3.
 *
 * <p>26.2 has {@code LocalPlayer#swing(InteractionHand)}, which plays the animation and sends
 * {@code ServerboundSwingPacket}, and stores the swing animation in
 * {@code ItemStack#getSwingAnimation()}. 26.3 removed the one-argument overload, split the animation
 * into {@code getAttackAnimation()} and {@code getInteractAnimation()}, and sends
 * {@code ServerboundPunchPacket} separately for attacks and block breaking. The methods and packet
 * are resolved once at class initialisation so one jar works on both versions.</p>
 */
final class ClientCompat {
	private static final Method SWING_WITH_ANIMATION = publicMethod(
			LocalPlayer.class,
			"swing",
			InteractionHand.class,
			SwingAnimation.class,
			boolean.class);
	private static final Method SWING_PLAIN =
			publicMethod(LocalPlayer.class, "swing", InteractionHand.class);
	private static final Method INTERACT_ANIMATION =
			publicMethod(ItemStack.class, "getInteractAnimation");
	private static final Method ATTACK_ANIMATION =
			publicMethod(ItemStack.class, "getAttackAnimation");
	private static final Method SEND =
			publicMethod(ClientPacketListener.class, "send", Packet.class);
	private static final Object PUNCH_PACKET = punchPacket();
	private static final String CLIENT_SWING_SOURCE = clientSwingSource();

	private ClientCompat() {
	}

	/** @return true when a successful interaction was predicted locally and needs the swing */
	static boolean shouldSwing(InteractionResult result) {
		return result instanceof InteractionResult.Success success
				&& CLIENT_SWING_SOURCE.equals(success.swingSource().name());
	}

	/** Swings the main hand after a right click, using the item's interaction animation on 26.3. */
	static void swingForUse(LocalPlayer player) {
		swing(player, INTERACT_ANIMATION);
	}

	/** Swings the main hand for block breaking and sends the punch packet required by 26.3. */
	static void swingForAttack(LocalPlayer player) {
		swing(player, ATTACK_ANIMATION);

		if (PUNCH_PACKET != null && SEND != null && player.connection != null) {
			try {
				SEND.invoke(player.connection, PUNCH_PACKET);
			} catch (ReflectiveOperationException exception) {
				CraftCmdMod.LOGGER.warn("[craftcmd] could not send punch packet", exception);
			}
		}
	}

	private static void swing(LocalPlayer player, Method animationGetter) {
		if (SWING_WITH_ANIMATION != null) {
			SwingAnimation animation = animation(animationGetter, player.getMainHandItem());

			try {
				SWING_WITH_ANIMATION.invoke(player, InteractionHand.MAIN_HAND, animation, false);
			} catch (ReflectiveOperationException exception) {
				CraftCmdMod.LOGGER.warn("[craftcmd] could not play swing animation", exception);
			}
		} else if (SWING_PLAIN != null) {
			try {
				SWING_PLAIN.invoke(player, InteractionHand.MAIN_HAND);
			} catch (ReflectiveOperationException exception) {
				CraftCmdMod.LOGGER.warn("[craftcmd] could not swing hand", exception);
			}
		}
	}

	private static SwingAnimation animation(Method getter, ItemStack stack) {
		if (getter != null) {
			try {
				return (SwingAnimation) getter.invoke(stack);
			} catch (ReflectiveOperationException exception) {
				CraftCmdMod.LOGGER.warn("[craftcmd] could not read swing animation", exception);
			}
		}

		return SwingAnimation.DEFAULT;
	}

	private static Object punchPacket() {
		try {
			Class<?> packet = Class.forName("net.minecraft.network.protocol.game.ServerboundPunchPacket");
			Field instance = packet.getField("INSTANCE");
			return instance.get(null);
		} catch (ReflectiveOperationException | LinkageError missing) {
			// 26.2 does not have this packet; the plain swing already sends the equivalent one.
			return null;
		}
	}

	private static String clientSwingSource() {
		for (InteractionResult.SwingSource source : InteractionResult.SwingSource.values()) {
			if (source.name().equals("PREDICTED")) {
				return "PREDICTED";
			}
		}

		return "CLIENT";
	}

	private static Method publicMethod(Class<?> type, String name, Class<?>... parameters) {
		try {
			return type.getMethod(name, parameters);
		} catch (NoSuchMethodException missing) {
			return null;
		}
	}
}
