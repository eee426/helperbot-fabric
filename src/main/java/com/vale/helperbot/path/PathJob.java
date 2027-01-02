package com.vale.helperbot.path;

import com.vale.helperbot.rules.Budgets;
import com.vale.helperbot.HelperBot;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A path search running on the background thread, on a {@link Snapshot} of the world taken when
 * it was made. The server thread polls it once a tick and takes the result when it's there.
 * <p>
 * All bots share one background thread: the server has few cores, and the game's own chunk work
 * needs some. A search no longer wanted is cancelled; it stops at its next check.
 * <p>
 * The way up for air doesn't queue, nor a fight's to its mob: it's worked out between two slices of whatever is under way (see
 * {@link #runUrgent}). A fraction of a millisecond's work, it waited behind a search of ten seconds, put
 * by and still going (RouteSearch#keepQuestionOnly), the bot standing there holding its breath till it drowned (WB11).
 */
public final class PathJob {
	private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HelperBot pathfinder");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});

	private final LocalPathfinder search;
	private final AtomicBoolean cancelled = new AtomicBoolean();
	/** Counted down once the search has ended, however it did. */
	private final CountDownLatch ended = new CountDownLatch(1);
	private volatile boolean failed;
	/** What went wrong, if it failed (for the bot's log). */
	private volatile String error;
	/** Time the search took on the background thread. */
	private volatile long nanos;

	/** Those that don't wait for the search under way: taken off here between two slices of it, or when there's none. */
	private static final ConcurrentLinkedQueue<PathJob> URGENT = new ConcurrentLinkedQueue<>();

	/**
	 * Starts the search (made on the server thread, on a snapshot) in the background.
	 *
	 * @param urgent the bot can't wait for it: ahead of any other, the one under way included
	 */
	public PathJob(LocalPathfinder search, boolean urgent) {
		this.search = search;
		if (urgent) {
			URGENT.add(this);
			POOL.execute(PathJob::runUrgent);
		} else {
			POOL.execute(this::run);
		}
	}

	/** The search this thread is running; null: this isn't the thread searches run on, or it has none. */
	private static final ThreadLocal<PathJob> RUNNING = new ThreadLocal<>();

	/**
	 * For what takes long within one slice of a search: those that can't wait are run here, if it's on the searches' own
	 * thread. Returns the time it took.
	 */
	static long yieldToUrgent() {
		return URGENT.isEmpty() || RUNNING.get() == null ? 0 : runUrgent();
	}

	/**
	 * For the same: the search this thread is at is no longer wanted, so whatever it's at may stop, with any answer. Going on to the end of it
	 * would keep the next one waiting, and with it the bot, back from a breath, for up to 13 seconds (WB12).
	 */
	static boolean calledOff() {
		PathJob job = RUNNING.get();
		return job != null && job.cancelled.get();
	}

	/** Runs the urgent ones there are, to the end each; returns the time it took. */
	private static long runUrgent() {
		long started = System.nanoTime();
		PathJob job = URGENT.poll();
		if (job == null) {
			return 0;
		}
		for (; job != null; job = URGENT.poll()) {
			job.run();
		}
		return System.nanoTime() - started;
	}

	private static final java.util.concurrent.atomic.AtomicInteger IDS = new java.util.concurrent.atomic.AtomicInteger();
	/** Who asked and what for, once {@link #trace} is called: then its end goes into the record too. */
	private volatile net.minecraft.world.entity.Entity traceWho;
	private volatile String traceKind;
	private int traceId;
	private final AtomicBoolean endTraced = new AtomicBoolean();

	/** Into the record (see Trace): this search's question now, its answer once it's done. */
	public PathJob trace(net.minecraft.world.entity.Entity who, String kind) {
		if (!com.vale.helperbot.trace.Trace.on()) {
			return this;
		}
		traceId = IDS.incrementAndGet();
		java.util.Map<String, Object> m = com.vale.helperbot.trace.Trace.fields("id", traceId, "kind", kind);
		m.putAll(search.traceStart());
		com.vale.helperbot.trace.Trace.event(who, "search.start", m);
		traceKind = kind;
		traceWho = who;
		if (done()) {
			traceEnd(); // (done before it was asked: a short search)
		}
		return this;
	}

	private void traceEnd() {
		net.minecraft.world.entity.Entity who = traceWho;
		if (who == null || !endTraced.compareAndSet(false, true)) {
			return;
		}
		java.util.Map<String, Object> m = com.vale.helperbot.trace.Trace.fields("id", traceId, "kind", traceKind,
				"ms", nanos / 1_000_000, "cancelled", cancelled.get(), "error", error);
		if (!failed) {
			m.putAll(search.traceEnd());
		}
		com.vale.helperbot.trace.Trace.event(who, "search.end", m);
	}

	private void run() {
		long started = System.nanoTime(), others = 0;
		PathJob outer = RUNNING.get(); // (one that can't wait is run in the middle of another)
		RUNNING.set(this);
		try {
			while (!cancelled.get() && !search.step(Budgets.Search.SLICE_NANOS)) { // (the node limit ends every search)
				others += runUrgent();
			}
			search.keepMap(); // (for the next search of the same: see KeptMaps. Not after an error, below)
			search.tellSeen();
		} catch (RuntimeException e) {
			HelperBot.LOGGER.error("Path search failed", e);
			error = e.toString();
			failed = true;
		} finally {
			RUNNING.set(outer);
			nanos = System.nanoTime() - started - others;
			ended.countDown();
			traceEnd();
		}
	}

	/**
	 * Waits up to {@code maxNanos} for the search to finish: a short search is then taken in the
	 * same tick, as before it ran in the background.
	 */
	public boolean await(long maxNanos) {
		long until = System.nanoTime() + maxNanos;
		while (!done() && System.nanoTime() < until) {
			Thread.onSpinWait();
		}
		return done();
	}

	/**
	 * Test runs only: the scene runner ticks the server as fast as it can, many times faster than
	 * the 20 ticks a second of a real server, while the background search runs at its own real
	 * speed. Without this, a search a real server has back within a tick or two would span dozens
	 * of test ticks, and the scenes would test a much slower bot than players get. Asleep, not spinning as in
	 * {@link #await}: with four servers side by side, the spinning would keep the searches off the processor (W65).
	 * Returns the time waited (not the bot's own time: see Perf#testWait).
	 */
	public long paceForTests() {
		if (TEST_TICK_NANOS == 0 || done()) {
			return 0;
		}
		long started = System.nanoTime();
		try {
			ended.await(TEST_TICK_NANOS, TimeUnit.NANOSECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return System.nanoTime() - started;
	}

	/**
	 * Wall time of a real tick, less the server's own work in it; 0 outside test runs (the scenes, and
	 * the long runs in real worlds, see SoakRunner: both tick faster than real).
	 */
	private static final long TEST_TICK_NANOS = System.getenv("HELPERBOT_SCENARIOS") != null
			|| (System.getenv("HELPERBOT_SOAK") != null && System.getenv("HELPERBOT_SOAK_REALTIME") == null) ? 40_000_000 : 0;

	public boolean done() {
		return ended.getCount() == 0;
	}

	public void cancel() {
		cancelled.set(true);
	}

	/** Background time of the search, the first time it's asked once done (then 0): for Perf. */
	public long takeNanos() {
		if (counted) {
			return 0;
		}
		counted = true;
		return nanos;
	}

	/** Read and written on the server thread only. */
	private boolean counted;

	/** The result once {@link #done()} (empty if the search failed). */
	public LocalPathfinder.Result result() {
		return failed ? LocalPathfinder.Result.EMPTY : search.result();
	}

	/** For the log when it found nothing: why (the error, or what the search saw). */
	public String diagnose() {
		return failed ? "后台搜索出错：" + error : search.diagnose();
	}

	/** See LocalPathfinder#airRejected. */
	public int airRejected() {
		return failed ? 0 : search.airRejected();
	}

	public double progressBlocks() {
		return failed ? 0 : search.progressBlocks();
	}

	/** See {@link LocalPathfinder#provenUnreachable()}. */
	public boolean provenUnreachable() {
		return !failed && search.provenUnreachable();
	}

	/** See {@link LocalPathfinder#shortOfBlocks()}. */
	public boolean shortOfBlocks() {
		return search.shortOfBlocks();
	}

	/** See {@link LocalPathfinder#nodes()}. */
	public int nodes() {
		return search.nodes();
	}

	/** See {@link LocalPathfinder#moreToTheSides()}. */
	public boolean moreToTheSides() {
		return search.moreToTheSides();
	}

	/** See {@link LocalPathfinder#hitNodeLimit()}. */
	public boolean hitNodeLimit() {
		return search.hitNodeLimit();
	}

	public LocalPathfinder.Limits limits() {
		return search.limits();
	}

	private Asked asked;

	/** What it was asked, for when it comes to nothing (see {@link Asked}). */
	public PathJob asked(Asked asked) {
		this.asked = asked;
		return this;
	}

	public Asked asked() {
		return failed ? asked : asked.looked(search.looked());
	}
}
