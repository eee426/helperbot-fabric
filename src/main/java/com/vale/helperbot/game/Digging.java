package com.vale.helperbot.game;

import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * How fast a player digs, whatever the tool: what's theirs of the game's sum (Player#getDestroySpeed), effects
 * and attributes, as they were when it was asked. The game only does the sum for the tool in hand, there and
 * then; plans ask it of any tool in the bag, and in the background, so it's written out here, the one place.
 * It's standing, with the eyes out of the water: what being afloat does is the asker's to say (see
 * Air#digPenalty), and whether they're under. A scene holds it against the game's own answer (DG2): a version that digs otherwise shows.
 *
 * @param hand  speed added to whatever tool digs the block (the mining efficiency attribute, without the tool's own)
 * @param times all of it times this: haste, conduit power, mining fatigue, the block break speed attribute
 * @param under and times this with the eyes in water: a fifth, or all of it with Aqua Affinity (an attribute too)
 */
public record Digging(float hand, float times, float under) {
	public static Digging of(Player p) {
		float times = (float) p.getAttributeValue(Attributes.BLOCK_BREAK_SPEED);
		if (MobEffectUtil.hasDigSpeed(p)) {
			times *= 1 + (MobEffectUtil.getDigSpeedAmplification(p) + 1) * 0.2f;
		}
		var fatigue = p.getEffect(MobEffects.MINING_FATIGUE);
		if (fatigue != null) {
			times *= switch (fatigue.getAmplifier()) {
				case 0 -> 0.3f;
				case 1 -> 0.09f;
				case 2 -> 0.0027f;
				default -> 8.1e-4f;
			};
		}
		return new Digging((float) p.getAttributeBaseValue(Attributes.MINING_EFFICIENCY), times, (float) p.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED));
	}

	/** Whoever carries this bag: as they are now, or for a copy ({@link #copyBag}) as they were when it was made. */
	public static Digging of(Inventory bag) {
		return bag instanceof Copy copy ? copy.digging : of(bag.player);
	}

	/** Speed on this block with {@code tool} in hand (empty: the bare hand). */
	public float speed(ItemStack tool, BlockState state) {
		float speed = tool.getDestroySpeed(state);
		return (speed > 1 ? speed + hand + (float) Vitals.miningEfficiency(tool) : speed) * times;
	}

	/** Share of the block dug in a tick (BlockState#getDestroyProgress): 1 or more and it goes at the first hit. */
	public float progress(ItemStack tool, BlockState state, float hardness) {
		return speed(tool, state) / hardness / (rightTool(tool, state) ? 30 : 100);
	}

	/** The block may drop something for {@code tool} (empty: the bare hand): it takes no particular one, or this is one. */
	public static boolean rightTool(ItemStack tool, BlockState state) {
		return !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
	}

	/** What's in the player's bag, copied, with how they dig now: to work things out with in the background. */
	public static Inventory copyBag(Player player) {
		Inventory copy = new Copy(player);
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			copy.setItem(slot, player.getInventory().getItem(slot).copy());
		}
		return copy;
	}

	private static final class Copy extends Inventory {
		private final Digging digging;

		private Copy(Player player) {
			super(player, new EntityEquipment());
			digging = of(player);
		}
	}
}
