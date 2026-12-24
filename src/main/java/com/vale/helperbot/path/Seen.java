package com.vale.helperbot.path;

import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.concurrent.atomic.AtomicLong;

/**
 * What the searches of one trip that only go part of the way have got to (see memory/Memory.Trip#seen).
 * <p>
 * Past its window a search has only the trip estimate to go by, and by that a road that ends round the corner
 * is the best there is. Having gone there, seen it end and come back, it saw what it had seen the first time,
 * worked out the same, and went again (LP1; in the Nether, 63 times in 24 trips). So what's remembered is what
 * was got to: a block with more of the window round it has been <i>seen past</i>; one where the window ended, or
 * what's loaded, is a <i>way out</i> nobody has seen past yet. A window's edge that was seen past before is no
 * way out, as long as there's one that wasn't (see BlockMap#leftFrom). Every stretch so ends somewhere there's
 * something new to see from, and with no way out left there's no way ({@link #nothingLeft}): said at once,
 * instead of going round it all again till the no-progress timer calls it off (LP7).
 * <p>
 * Only what was got to: a road seen through the wall of a dead end hasn't been seen past, and taken for it the
 * way that was right looked no better than going back in (LP11).
 * <p>
 * Told by each search as it's done, on the searches' thread; asked there, and on the server thread.
 */
public final class Seen {
	/** Stands for what's been seen, for whoever keeps something worked out from it (see KeptMaps): never the same for two. */
	private static final AtomicLong VERSIONS = new AtomicLong();

	/** Seen past, with what the search that got there last had as left from it, ticks. */
	private final Long2DoubleOpenHashMap past = new Long2DoubleOpenHashMap();
	private final LongOpenHashSet waysOut = new LongOpenHashSet();
	/** Every search went through all there was to get to: none stopped short, and nothing was turned down that may do later. */
	private boolean throughAll = true;
	private long version = VERSIONS.incrementAndGet();

	public Seen() {
		past.defaultReturnValue(Double.NaN);
	}

	/** What's left from here, if it's been seen past; NaN if it hasn't. */
	synchronized double leftFrom(long pos) {
		return past.get(pos);
	}

	/**
	 * A search is done: the blocks it got to, with what's left from each as it had it, those of them where it could
	 * have gone on had the window or what's loaded gone on, and whether it went through all it could get to.
	 */
	synchronized void add(Long2DoubleMap gotTo, LongSet ends, boolean wentThroughAll) {
		// Shut in, if it went through all and nowhere came to an end of what it saw: that's all there is from here, whatever was
		// got to from elsewhere (further along a flooded cave, on a breath drawn in there, than one from the air hole goes: WB4).
		boolean shutIn = wentThroughAll && ends.isEmpty();
		boolean news = shutIn ? !throughAll || !waysOut.isEmpty() : throughAll && !wentThroughAll;
		throughAll = shutIn || throughAll && wentThroughAll;
		if (shutIn) {
			waysOut.clear();
		}
		for (Long2DoubleMap.Entry e : gotTo.long2DoubleEntrySet()) {
			long pos = e.getLongKey();
			if (!ends.contains(pos)) {
				news |= past.put(pos, e.getDoubleValue()) != e.getDoubleValue();
				waysOut.remove(pos);
			} else if (!past.containsKey(pos)) {
				news |= waysOut.add(pos);
			}
		}
		if (news) {
			version = VERSIONS.incrementAndGet();
		}
	}

	/** All there is to get to has been seen past, and it's not there. (Not before a search has said so.) */
	public synchronized boolean nothingLeft() {
		return throughAll && waysOut.isEmpty() && !past.isEmpty();
	}

	synchronized long version() {
		return version;
	}

	/** For the record (see Trace). */
	synchronized int waysOut() {
		return waysOut.size();
	}
}
