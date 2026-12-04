package com.vale.helperbot.bot;

import com.vale.helperbot.rules.Budgets;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the blocks a task mined dropped, as seen right when they broke: for checking a block dropped
 * what its loot table says (GatherTask#checkDrop), even if the drop has floated off or been picked
 * up since. Items that appear near the block at that moment are its drops (told apart by their age).
 * <p>
 * Collecting items is no part of this: whatever lies on the ground is a source for the task like
 * the blocks are (see task/DropFetch). This used to be a layer of its own, collecting only what the
 * bot itself had dropped and giving an item up for good after 10 seconds.
 */
public final class Loot {

	/** One place things died or broke, and what dropped there (kept in Memory.Timed#lootEvents). */
	public static final class Event {
		final Vec3 pos;
		final int tick;
		final Set<Item> spawned = new HashSet<>();

		Event(Vec3 pos, int tick) {
			this.pos = pos;
			this.tick = tick;
		}

		AABB area() {
			return new AABB(pos.x - Budgets.Loot.SPREAD_XZ, pos.y - Budgets.Loot.SPREAD_DOWN, pos.z - Budgets.Loot.SPREAD_XZ,
					pos.x + Budgets.Loot.SPREAD_XZ, pos.y + Budgets.Loot.SPREAD_UP, pos.z + Budgets.Loot.SPREAD_XZ);
		}
	}

	private final BotPlayer bot;

	Loot(BotPlayer bot) {
		this.bot = bot;
	}

	/**
	 * A block mined for a task at {@code tick} (when it broke, which may be a while before the
	 * task got round to reporting it).
	 */
	public void onBreak(BlockPos pos, int tick) {
		Event e = new Event(Vec3.atCenterOf(pos), tick);
		bot.memory().timed.lootEvents.addLast(e);
		while (bot.memory().timed.lootEvents.size() > Budgets.Loot.MAX_EVENTS) {
			bot.memory().timed.lootEvents.removeFirst();
		}
		// Note what came out right away: by the time it's reported, the spawn window may be over.
		noteSpawned(e);
	}

	/** Items that appeared within the spawn window after the event, as far as can be told now. */
	private void noteSpawned(Event e) {
		int since = bot.tickCount - e.tick;
		for (ItemEntity item : bot.level().getEntitiesOfClass(ItemEntity.class, e.area(),
				i -> i.isAlive() && i.getAge() <= since + 2 && i.getAge() >= since - Budgets.Loot.SPAWN_WINDOW - 2)) {
			e.spawned.add(item.getItem().getItem());
		}
	}

	/** Every tick, whatever else is going on: note what each fresh break dropped. */
	void observe() {
		bot.memory().timed.lootEvents.removeIf(e -> bot.tickCount - e.tick > Budgets.Loot.MEMORY_TICKS || e.pos.distanceTo(bot.position()) > Budgets.Loot.MAX_DISTANCE);
		for (Event e : bot.memory().timed.lootEvents) {
			if (bot.tickCount - e.tick <= Budgets.Loot.SPAWN_WINDOW) {
				noteSpawned(e);
			}
		}
	}

	/**
	 * Did breaking {@code pos} at {@code tick} drop {@code item}? Looks at what appeared right
	 * then, so it's true even if the drop has floated off or been picked up since.
	 */
	public boolean dropped(BlockPos pos, int tick, Item item) {
		Vec3 c = Vec3.atCenterOf(pos);
		for (Event e : bot.memory().timed.lootEvents) {
			if (e.tick == tick && e.pos.equals(c)) {
				// Or it was picked up (walking past it) before the break was even reported.
				return e.spawned.contains(item) || bot.memory().timed.lastPickup.getOrDefault(item, Integer.MIN_VALUE) >= tick;
			}
		}
		return false;
	}


	void onPickup(Item item) {
		bot.memory().timed.lastPickup.put(item, bot.tickCount);
	}
}
