package com.vale.helperbot.task;

import com.vale.helperbot.game.Furnace;
import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.knowledge.CraftPlanner;
import com.vale.helperbot.game.RecipeIndex;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/**
 * Smelts N items in the bot's own furnace, at vanilla speed: put the furnace down, load inputs and
 * fuel (64 at a time, the slot limit), wait while it cooks, take the results, pick the furnace up.
 */
final class SmeltStep {

	private enum Phase {
		PLACE, LOAD, WAIT, UNLOAD, PICK_UP
	}

	private final ServerPlayer requester;
	private final RecipeIndex.Smelt recipe;
	private final int total;
	private final Station furnace;
	private Phase phase = Phase.PLACE;
	private int loaded;
	private int collected;
	private int stalled;
	private int lastInputCount = -1;
	private String failure;

	SmeltStep(ServerPlayer requester, CraftPlanner.Smelt action, OutOfReach unreachable) {
		this.furnace = new Station(Items.FURNACE, Blocks.FURNACE, unreachable);
		this.requester = requester;
		this.recipe = action.recipe();
		this.total = action.count();
	}

	String failure() {
		return failure;
	}

	BotTask.Status tick(BotPlayer bot) {
		switch (phase) {
			case PLACE -> {
				BotTask.Status s = furnace.placeTick(bot);
				if (s == BotTask.Status.FAILED) {
					failure = furnace.failure();
					return BotTask.Status.FAILED;
				}
				if (s == BotTask.Status.DONE) {
					phase = Phase.LOAD;
				}
			}
			case LOAD -> {
				return load(bot);
			}
			case WAIT -> {
				return waitForResults(bot);
			}
			case UNLOAD -> {
				Furnace entity = entity(bot);
				if (entity != null) {
					for (ItemStack s : entity.takeAll()) {
						give(bot, s);
					}
					entity.changed();
				}
				phase = Phase.PICK_UP;
			}
			case PICK_UP -> {
				return furnace.retrieve(bot, requester);
			}
		}
		return BotTask.Status.RUNNING;
	}

	private Furnace entity(BotPlayer bot) {
		return Furnace.at(bot.level(), furnace.pos());
	}

	/** Next batch of inputs (up to a stack of one kind) plus enough fuel for it. */
	private BotTask.Status load(BotPlayer bot) {
		Furnace entity = entity(bot);
		if (entity == null) {
			failure = "熔炉不见了";
			return BotTask.Status.FAILED;
		}
		Inventory inv = bot.getInventory();
		bot.movement().hands().lookAt(net.minecraft.world.phys.Vec3.atCenterOf(furnace.pos()));
		if (entity.input().isEmpty()) {
			ItemStack batch = take(inv, s -> recipe.input().contains(s.getItem()), Math.min(64, total - loaded));
			if (batch.isEmpty()) {
				failure = "要熔炼的材料不够了";
				phase = Phase.UNLOAD;
				return collected > 0 ? BotTask.Status.RUNNING : BotTask.Status.FAILED;
			}
			loaded += batch.getCount();
			entity.setInput(batch);
		}
		if (!topUpFuel(bot, entity)) {
			failure = "没有燃料了";
			phase = Phase.UNLOAD;
			return BotTask.Status.RUNNING;
		}
		entity.changed();
		phase = Phase.WAIT;
		return BotTask.Status.RUNNING;
	}

	/** Make sure there's fuel for what's in the input slot. False if none can be found. */
	private boolean topUpFuel(BotPlayer bot, Furnace entity) {
		ItemStack current = entity.fuel();
		int needTicks = entity.input().getCount() * recipe.cookingTime();
		int haveTicks = current.isEmpty() ? 0 : current.getCount() * Furnace.burnTicks(bot.level(), current);
		if (haveTicks >= needTicks || isLit(bot) && !current.isEmpty()) {
			return true;
		}
		Inventory inv = bot.getInventory();
		// The best fuel we have that isn't what we're smelting; same kind as the slot already holds.
		ItemStack best = ItemStack.EMPTY;
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			ItemStack s = inv.getItem(i);
			if (!s.isEmpty() && Furnace.isFuel(bot.level(), s) && !s.is(Items.LAVA_BUCKET) && !recipe.input().contains(s.getItem())
					&& (current.isEmpty() || ItemStack.isSameItemSameComponents(s, current))
					&& Furnace.burnTicks(bot.level(), s) > (best.isEmpty() ? 0 : Furnace.burnTicks(bot.level(), best))) {
				best = s;
			}
		}
		if (best.isEmpty()) {
			return !current.isEmpty();
		}
		int per = Furnace.burnTicks(bot.level(), best);
		int units = Math.max(1, Math.ceilDiv(needTicks - haveTicks, per));
		Item fuelItem = best.getItem();
		ItemStack add = take(inv, s -> s.is(fuelItem), Math.min(units, 64 - current.getCount()));
		if (add.isEmpty()) {
			return !current.isEmpty();
		}
		if (current.isEmpty()) {
			entity.setFuel(add);
		} else {
			current.grow(add.getCount());
		}
		return true;
	}

	private boolean isLit(BotPlayer bot) {
		Furnace f = entity(bot);
		return f != null && f.lit();
	}

	private BotTask.Status waitForResults(BotPlayer bot) {
		Furnace entity = entity(bot);
		if (entity == null) {
			failure = "熔炉不见了";
			return BotTask.Status.FAILED;
		}
		ItemStack result = entity.takeResult();
		if (!result.isEmpty()) {
			collected += result.getCount();
			give(bot, result);
			entity.changed();
		}
		int inputLeft = entity.input().getCount();
		if (inputLeft == 0) {
			stalled = 0;
			lastInputCount = -1;
			phase = loaded >= total ? Phase.UNLOAD : Phase.LOAD;
			return BotTask.Status.RUNNING;
		}
		// Ran out of fuel mid-batch: add more.
		if (!isLit(bot) && entity.fuel().isEmpty() && !topUpFuel(bot, entity)) {
			failure = "燃料烧完了";
			phase = Phase.UNLOAD;
			return BotTask.Status.RUNNING;
		}
		if (inputLeft == lastInputCount) {
			if (++stalled > Budgets.Steps.STALL_TICKS) {
				failure = "熔炉不工作了";
				phase = Phase.UNLOAD;
			}
		} else {
			stalled = 0;
			lastInputCount = inputLeft;
		}
		return BotTask.Status.RUNNING;
	}

	/** Removes up to {@code max} items matching {@code match}, all of the first matching kind. */
	private static ItemStack take(Inventory inv, java.util.function.Predicate<ItemStack> match, int max) {
		ItemStack result = ItemStack.EMPTY;
		for (int i = 0; i < inv.getContainerSize() && (result.isEmpty() || result.getCount() < max); i++) {
			ItemStack s = inv.getItem(i);
			if (s.isEmpty() || !match.test(s) || (!result.isEmpty() && !ItemStack.isSameItemSameComponents(s, result))) {
				continue;
			}
			int n = Math.min(s.getCount(), max - (result.isEmpty() ? 0 : result.getCount()));
			ItemStack part = s.split(n);
			if (result.isEmpty()) {
				result = part;
			} else {
				result.grow(part.getCount());
			}
		}
		return result;
	}

	private static void give(BotPlayer bot, ItemStack stack) {
		if (!stack.isEmpty() && !bot.getInventory().add(stack)) {
			bot.drop(stack, false);
		}
	}

	Component describe() {
		return Component.literal("熔炼 ").append(CraftPlanner.name(recipe.result()))
				.append("（" + collected + "/" + total * recipe.resultCount() + "）");
	}
}
