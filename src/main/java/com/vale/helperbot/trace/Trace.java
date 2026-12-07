package com.vale.helperbot.trace;

import com.vale.helperbot.HelperBot;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * The full record of a test run: every decision with what it went by, one JSON object a line
 * ({@code trace.jsonl}), for finding out afterwards why it did what it did without running it
 * again. The bot's log ({@code BotPlayer#log}) says what it decided, for people; this says on what
 * (the candidates and their costs, where a search started, how far it got, what was put on which
 * list and why). Each line: {@code t} (server tick), {@code bot}, {@code type}, then the event's
 * own fields; {@code ctx} too while a test scene runs.
 * <p>
 * Only test runs open it (the scenes, the soak runs); anywhere else {@link #on()} is false and
 * nothing is built or written. Callers with anything costly to put together check {@link #on()}
 * first. It only records: nothing reads it back to decide anything.
 * <p>
 * Events may come from the pathfinder's thread too: writing is synchronized, and {@code t} is the
 * last tick the server finished.
 */
public final class Trace {
	private Trace() {
	}

	private static volatile BufferedWriter out;
	private static volatile int tick;
	private static volatile String context;
	private static boolean ticking;
	private static final Object LOCK = new Object();

	/** Is a record being kept? */
	public static boolean on() {
		return out != null;
	}

	/** Starts the record in {@code file} (appended to), until the server stops. */
	public static void open(MinecraftServer server, Path file) {
		try {
			Files.createDirectories(file.getParent());
			BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			synchronized (LOCK) {
				out = w;
			}
		} catch (IOException e) {
			HelperBot.LOGGER.warn("TRACE: can't open {}: {}", file, e.toString());
			return;
		}
		tick = server.getTickCount();
		if (!ticking) {
			ticking = true;
			ServerTickEvents.END_SERVER_TICK.register(s -> {
				tick = s.getTickCount();
				flush();
			});
			net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(s -> close());
		}
	}

	/** What's going on around the events, for every line until changed (a test scene's id); null: nothing. */
	public static void context(String what) {
		context = what;
	}

	/**
	 * One event. {@code fields}: name, value, name, value... Values may be numbers, text, booleans,
	 * positions, vectors, items, entity types, entities, components, enums, collections, maps, or
	 * anything else (written as its toString).
	 */
	public static void event(Entity who, String type, Object... fields) {
		BufferedWriter w = out;
		if (w == null) {
			return;
		}
		StringBuilder s = new StringBuilder(160);
		s.append("{\"t\":").append(tick);
		if (who != null) {
			s.append(",\"bot\":");
			string(s, who.getName().getString());
		}
		s.append(",\"type\":");
		string(s, type);
		String ctx = context;
		if (ctx != null) {
			s.append(",\"ctx\":");
			string(s, ctx);
		}
		for (int i = 0; i + 1 < fields.length; i += 2) {
			s.append(',');
			string(s, String.valueOf(fields[i]));
			s.append(':');
			value(s, fields[i + 1], 0);
		}
		s.append("}\n");
		synchronized (LOCK) {
			if (out == null) {
				return;
			}
			try {
				out.write(s.toString());
			} catch (IOException e) {
				HelperBot.LOGGER.warn("TRACE: write failed, record stopped: {}", e.toString());
				out = null;
			}
		}
	}

	/** One event, its fields in a map (see {@link #fields}). */
	public static void event(Entity who, String type, Map<String, Object> fields) {
		if (out == null) {
			return;
		}
		Object[] kv = new Object[fields.size() * 2];
		int i = 0;
		for (Map.Entry<String, Object> e : fields.entrySet()) {
			kv[i++] = e.getKey();
			kv[i++] = e.getValue();
		}
		event(who, type, kv);
	}

	/**
	 * Something put on one of the bot's lists (see memory/Memory): which list, what, where, why. Every
	 * "not again for a while" and "not this order" goes through here, so the record says what it
	 * stopped trying and on what grounds.
	 */
	public static void remember(Entity who, String list, Object what, Object at, String why) {
		event(who, "memory", "list", list, "what", what, "at", at, "why", why);
	}

	/** For the values of {@link #event}: a name-value map in the given order. */
	public static Map<String, Object> fields(Object... fields) {
		Map<String, Object> m = new java.util.LinkedHashMap<>();
		for (int i = 0; i + 1 < fields.length; i += 2) {
			m.put(String.valueOf(fields[i]), fields[i + 1]);
		}
		return m;
	}

	private static void flush() {
		synchronized (LOCK) {
			if (out != null) {
				try {
					out.flush();
				} catch (IOException e) {
					out = null;
				}
			}
		}
	}

	private static void close() {
		synchronized (LOCK) {
			if (out != null) {
				try {
					out.close();
				} catch (IOException ignored) {
					// nothing more to write
				}
				out = null;
			}
		}
	}

	private static void value(StringBuilder s, Object v, int depth) {
		if (v == null) {
			s.append("null");
		} else if (v instanceof Boolean || v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) {
			s.append(v);
		} else if (v instanceof Number n) {
			double d = n.doubleValue();
			if (Double.isNaN(d) || Double.isInfinite(d)) {
				string(s, String.valueOf(d));
			} else if (Math.abs(d) >= 1e15) {
				string(s, d > 0 ? "max" : "-max"); // (Double.MAX_VALUE for "none" in the code)
			} else if (d == Math.rint(d) && Math.abs(d) < 1e15) {
				s.append((long) d);
			} else {
				s.append(String.format(Locale.ROOT, "%.2f", d));
			}
		} else if (v instanceof BlockPos p) {
			s.append('[').append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ()).append(']');
		} else if (v instanceof Vec3 p) {
			s.append(String.format(Locale.ROOT, "[%.2f,%.2f,%.2f]", p.x, p.y, p.z));
		} else if (v instanceof Item item) {
			string(s, BuiltInRegistries.ITEM.getKey(item).getPath());
		} else if (v instanceof EntityType<?> et) {
			string(s, BuiltInRegistries.ENTITY_TYPE.getKey(et).getPath());
		} else if (v instanceof Entity e && depth < 3) {
			value(s, fields("type", e.getType(), "id", e.getUUID().toString().substring(0, 8), "pos", e.blockPosition()), depth + 1);
		} else if (v instanceof Component c) {
			string(s, c.getString());
		} else if (v instanceof Enum<?> e) {
			string(s, e.name());
		} else if (v instanceof Map<?, ?> m && depth < 6) {
			s.append('{');
			boolean first = true;
			for (Map.Entry<?, ?> e : m.entrySet()) {
				if (!first) {
					s.append(',');
				}
				first = false;
				string(s, e.getKey() instanceof Item || e.getKey() instanceof EntityType<?> ? json(e.getKey()) : String.valueOf(e.getKey()));
				s.append(':');
				value(s, e.getValue(), depth + 1);
			}
			s.append('}');
		} else if (v instanceof Collection<?> c && depth < 6) {
			s.append('[');
			boolean first = true;
			for (Object o : c) {
				if (!first) {
					s.append(',');
				}
				first = false;
				value(s, o, depth + 1);
			}
			s.append(']');
		} else if (v instanceof Object[] a && depth < 6) {
			value(s, java.util.Arrays.asList(a), depth);
		} else {
			string(s, String.valueOf(v));
		}
	}

	/** An item's or entity type's name as a map key. */
	private static String json(Object key) {
		StringBuilder s = new StringBuilder();
		value(s, key, 0);
		return s.substring(1, s.length() - 1);
	}

	private static void string(StringBuilder s, String v) {
		s.append('"');
		for (int i = 0; i < v.length(); i++) {
			char c = v.charAt(i);
			switch (c) {
				case '"' -> s.append("\\\"");
				case '\\' -> s.append("\\\\");
				case '\n' -> s.append("\\n");
				case '\r' -> s.append("\\r");
				case '\t' -> s.append("\\t");
				default -> {
					if (c < 0x20) {
						s.append(String.format("\\u%04x", (int) c));
					} else {
						s.append(c);
					}
				}
			}
		}
		s.append('"');
	}
}
