package com.vale.helperbot.path;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One move between two foot cells, with what's done in it, in order.
 *
 * @param last the last thing done, each holding the one before (see Doing); in order: {@link #doings}
 */
public record PathStep(BlockPos from, BlockPos to, Doing last) {
	/** What's done in it, first to last. */
	public List<Doing> doings() {
		List<Doing> all = new ArrayList<>(4);
		for (Doing d = last; d != null; d = d.before()) {
			all.add(d);
		}
		Collections.reverse(all);
		return all;
	}

	private boolean has(Doing.Kind a, Doing.Kind b) {
		for (Doing d = last; d != null; d = d.before()) {
			if (d.kind() == a || d.kind() == b) {
				return true;
			}
		}
		return false;
	}

	/** It mines something. */
	public boolean digs() {
		return has(Doing.Kind.DIG, Doing.Kind.DIG);
	}

	/** It lays a block. */
	public boolean lays() {
		return has(Doing.Kind.LAY, Doing.Kind.PILLAR);
	}

	public boolean changesWorld() {
		return digs() || lays();
	}

	/** The blocks it mines, first to last. */
	public List<BlockPos> toBreak() {
		return doings().stream().filter(d -> d.kind() == Doing.Kind.DIG).map(Doing::at).toList();
	}

	/** Where it lays a block; null: it doesn't. */
	public BlockPos place() {
		return doings().stream().filter(d -> d.kind() == Doing.Kind.LAY || d.kind() == Doing.Kind.PILLAR).map(Doing::at).findFirst().orElse(null);
	}

	/** The same things done to the same blocks, whatever the time planned for each. */
	public boolean sameAs(PathStep other) {
		if (other == null || !from.equals(other.from) || !to.equals(other.to)) {
			return false;
		}
		Doing a = last, b = other.last;
		while (a != null && b != null && a.kind() == b.kind() && a.at().equals(b.at())) {
			a = a.before();
			b = b.before();
		}
		return a == null && b == null;
	}

	/** For the log: how it goes there in the end, and up or down. */
	public String name() {
		int up = to.getY() - from.getY();
		return last.kind() + (last.kind() != Doing.Kind.WALK || up == 0 ? "" : up > 0 ? " up" : " down");
	}
}
