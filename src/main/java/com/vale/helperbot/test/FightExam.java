package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.Ground;
import com.vale.helperbot.game.Attacks;
import com.vale.helperbot.path.BlockTable;
import com.vale.helperbot.path.Foothold;
import com.vale.helperbot.path.moves.OnFoot;
import com.vale.helperbot.rules.GameFacts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** What the fighting goes by (see game/Attacks) held against the game itself: the TH scenes. */
final class FightExam {
	private FightExam() {
	}

	/** What the exam came to, once it's over; null till then. */
	static String said;
	static boolean right;

	private abstract static class Exam implements BotTask {
		int tick;

		@Override
		public void onEnd(BotPlayer bot, Status status) {
		}

		@Override
		public String describe() {
			return "考试";
		}
	}

	private static final class Shot {
		AbstractArrow arrow;
		Attacks.Flight flight;
		int seen, says = -1;
		boolean over;
	}

	/** Where it is at that tick of the exam: a second there, two standing, a second back, two standing. */
	private static double strolls(int tick) {
		int t = tick % 120;
		return 0.2806 * (t < 20 ? t : t < 60 ? 20 : t < 80 ? 80 - t : 0);
	}

	/**
	 * Arrows from all sides, one every three ticks, at a cow led about in the bot's turn of the tick (the bot itself would step aside): each, as it's first
	 * seen, is it going to hit, and when?
	 */
	static BotTask arrows(Arena a, int count) {
		said = null;
		Random random = new Random(7);
		List<Shot> shots = new ArrayList<>();
		return new Exam() {
			private int fired, hits, hitsSaid, wrong, offByTick;
			private double furthestOff;
			private Mob cow;

			@Override
			public Status tick(BotPlayer bot) {
				double x0 = a.origin.getX() + 0.5, y = Arena.SURFACE, z = a.origin.getZ() + 0.5;
				if (cow == null) {
					cow = a.spawn(EntityType.COW, 0, Arena.SURFACE, 0);
					cow.setNoAi(true);
					cow.setInvulnerable(true); // (an arrow that hits then bounces off, and flies on slowly)
				}
				double half = cow.getBbWidth() / 2, high = cow.getBbHeight();
				cow.setPos(x0 + strolls(tick), y, z);
				for (Shot s : shots) {
					if (s.over) {
						continue;
					}
					if (s.flight == null) {
						s.seen = tick;
						s.flight = Attacks.flying(cow, 32).stream().filter(f -> f.x == s.arrow.getX() && f.y == s.arrow.getY() && f.z == s.arrow.getZ()).findFirst().orElse(null);
						if (s.flight == null) {
							throw new IllegalStateException("箭没看见：" + s.arrow.position() + " " + s.arrow.getDeltaMovement());
						}
						Attacks.Flight f = Attacks.flying(cow, 32).stream().filter(o -> o.x == s.flight.x && o.y == s.flight.y && o.z == s.flight.z).findFirst().orElseThrow();
						for (int t = tick; t < tick + 60 && f.y > y && s.says < 0; t++) {
							f.go();
							double x = x0 + strolls(t);
							if (f.hit(x, y, z, half, high)) {
								s.says = t;
							}
						}
						continue;
					}
					boolean bounced = s.arrow.shakeTime == 0 && s.arrow.getDeltaMovement().length() < 0.7;
					if (bounced || s.arrow.shakeTime > 0 || s.arrow.isRemoved() || tick > s.seen + 60) {
						s.over = true;
						hits += bounced ? 1 : 0;
						hitsSaid += s.says >= 0 ? 1 : 0;
						if (bounced != s.says >= 0) {
							wrong++;
							bot.log(String.format(Locale.ROOT, "说%s，真的%s：第 %d 刻看见，现在 %d，说 %d，在 %s，靶子 %s", s.says >= 0 ? "中" : "不中", bounced ? "中" : "不中", s.seen, tick, s.says, s.arrow.position(), cow.position()));
						} else if (bounced && s.says != tick - 1) {
							offByTick++;
						}
						s.arrow.discard();
						continue;
					}
					s.flight.go(); // (what it did after the bot's turn in the last tick)
					furthestOff = Math.max(furthestOff, s.arrow.position().distanceTo(new net.minecraft.world.phys.Vec3(s.flight.x, s.flight.y, s.flight.z)));
				}
				if (fired < count && tick % 3 == 0) {
					fired++;
					double way = random.nextDouble() * 2 * Math.PI, far = 3 + random.nextDouble() * 12;
					Arrow arrow = new Arrow(a.level, cow.getX() + far * Math.cos(way), y + 1.64, cow.getZ() + far * Math.sin(way), new ItemStack(Items.ARROW), null);
					double dx = cow.getX() - arrow.getX(), dz = cow.getZ() - arrow.getZ();
					arrow.shoot(dx, y + 0.6 - arrow.getY() + far * 0.2, dz, 1.6f, 6);
					a.level.addFreshEntity(arrow);
					Shot s = new Shot();
					s.arrow = arrow;
					shots.add(s);
				}
				tick++;
				if (fired == count && shots.stream().allMatch(s -> s.over)) {
					right = wrong * 100 < count;
					said = String.format(Locale.ROOT, "%d 支箭，真中 %d，说中 %d，说错 %d（对 %.1f%%），中的时刻差了的 %d，位置最多差 %.4f 格",
							count, hits, hitsSaid, wrong, 100.0 * (count - wrong) / count, offByTick, furthestOff);
					cow.discard();
					return Status.DONE;
				}
				return Status.RUNNING;
			}
		};
	}

	/** One of each other kind that flies, in water those that go there: where it's said to be, and where it is, for 20 ticks. */
	static BotTask flights(Arena a) {
		said = null;
		java.util.Map<String, net.minecraft.world.entity.projectile.Projectile> all = new java.util.LinkedHashMap<>();
		java.util.Map<String, Attacks.Flight> flights = new java.util.HashMap<>();
		java.util.Map<String, Double> off = new java.util.LinkedHashMap<>();
		return new Exam() {
			@Override
			public Status tick(BotPlayer bot) {
				if (tick == 0) {
					all.put("水里的箭", new Arrow(a.level, a.origin.getX() + 0.5, 35, a.origin.getZ() - 10, new ItemStack(Items.ARROW), null));
					all.put("水里的三叉戟", new net.minecraft.world.entity.projectile.arrow.ThrownTrident(a.level, a.origin.getX() + 3.5, 35, a.origin.getZ() - 15, new ItemStack(Items.TRIDENT)));
					ItemStack harming = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.HARMING);
					all.put("药水", new net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion(a.level, a.origin.getX() + 6.5, 60, a.origin.getZ(), harming));
					all.put("烈焰弹", new net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball(a.level, a.origin.getX() + 9.5, 60, a.origin.getZ(), new net.minecraft.world.phys.Vec3(0.3, -0.1, 1)));
					var ghast = EntityType.FIREBALL.create(a.level, net.minecraft.world.entity.EntitySpawnReason.TRIGGERED);
					ghast.setPos(a.origin.getX() + 12.5, 60, a.origin.getZ());
					ghast.setDeltaMovement(0.02, -0.02, 0.1);
					all.put("恶魂火球", ghast);
					all.get("水里的箭").shoot(0.1, 0.1, 1, 1.6f, 0);
					all.get("水里的三叉戟").shoot(0.1, 0.1, 1, 1.6f, 0);
					all.get("药水").shoot(0.1, 0.3, 1, 0.75f, 0);
					all.values().forEach(a.level::addFreshEntity);
				} else {
					for (var e : all.entrySet()) {
						var p = e.getValue();
						Attacks.Flight f = flights.get(e.getKey());
						if (f == null) {
							// (In water it isn't known to be in it before its first tick there.)
							if (tick == 2) {
								f = Attacks.flying(bot, 80).stream().filter(o -> o.x == p.getX() && o.y == p.getY() && o.z == p.getZ()).findFirst().orElse(null);
								if (f != null) {
									flights.put(e.getKey(), f);
								}
							}
							continue;
						}
						f.go();
						if (!p.isRemoved() && p.getDeltaMovement().lengthSqr() > 0.01) {
							off.merge(e.getKey(), p.position().distanceTo(new net.minecraft.world.phys.Vec3(f.x, f.y, f.z)), Math::max);
						}
					}
				}
				if (++tick < 22) {
					return Status.RUNNING;
				}
				all.values().forEach(net.minecraft.world.entity.Entity::discard);
				right = off.size() == all.size() && off.values().stream().allMatch(d -> d < 0.05);
				said = "最多差几格：" + off;
				return Status.DONE;
			}
		};
	}

	/** One mob after another, from 12 blocks off at someone who just stands there: how fast it comes, from how far it strikes, how often. */
	static BotTask closing(Arena a, net.minecraft.server.level.ServerPlayer stands, List<EntityType<? extends Mob>> types) {
		said = null;
		StringBuilder all = new StringBuilder();
		return new Exam() {
			private int at = -1, struck, last;
			private Mob mob;
			private double x, z, fastest, soonest, sum;
			private int steps;
			private boolean allRight = true, swung;

			@Override
			public Status tick(BotPlayer bot) {
				if (mob == null) {
					if (++at == types.size()) {
						said = all.toString();
						right = allRight;
						return Status.DONE;
					}
					mob = types.get(at).spawn(a.level, a.at(12, Arena.SURFACE, 0), net.minecraft.world.entity.EntitySpawnReason.SPAWNER);
					mob.setBaby(false);
					x = mob.getX();
					z = mob.getZ();
					tick = struck = steps = 0;
					fastest = sum = 0;
					soonest = Double.NaN;
				}
				mob.setTarget(stands);
				tick++;
				double went = Math.hypot(mob.getX() - x, mob.getZ() - z), gap = Math.max(Math.abs(mob.getX() - stands.getX()), Math.abs(mob.getZ() - stands.getZ())) - 0.3 - mob.getBbWidth() / 2;
				x = mob.getX();
				z = mob.getZ();
				if (tick > 20 && gap > 2 && mob.onGround()) {
					fastest = Math.max(fastest, went);
					sum += went;
					steps++;
				}
				boolean strikes = mob.swinging && !swung;
				swung = mob.swinging;
				if (strikes) {
					if (++struck == 1) {
						soonest = gap;
					} else if (struck == 4) {
						double pace = Attacks.pace(mob);
						boolean ok = Math.abs(sum / steps - pace) < 0.03 && soonest <= Attacks.reach(mob) + 0.25;
						allRight &= ok;
						all.append(String.format(Locale.ROOT, "%s：每刻平均 %.3f 最快 %.3f（算的 %.3f），隔 %.2f 格打到（算的 %.2f），隔 %d 刻一下；", mob.getType().getDescription().getString(),
								sum / steps, fastest, pace, soonest, Attacks.reach(mob), tick - last));
						mob.discard();
						mob = null;
						swung = false;
						return Status.RUNNING;
					}
					last = tick;
				}
				if (tick > 600) {
					all.append(mob.getType().getDescription().getString()).append("：30 秒打不满 4 下（").append(struck).append("）；");
					allRight = false;
					mob.discard();
					mob = null;
				}
				return Status.RUNNING;
			}
		};
	}

	/** What a patch of ground may have in a column, on or in the floor. */
	private static final List<net.minecraft.world.level.block.state.BlockState> ODD = java.util.stream.Stream.of(net.minecraft.world.level.block.Blocks.STONE_SLAB, net.minecraft.world.level.block.Blocks.STONE,
			net.minecraft.world.level.block.Blocks.OAK_FENCE, net.minecraft.world.level.block.Blocks.LAVA, net.minecraft.world.level.block.Blocks.CACTUS, net.minecraft.world.level.block.Blocks.MAGMA_BLOCK,
			net.minecraft.world.level.block.Blocks.OAK_STAIRS, net.minecraft.world.level.block.Blocks.WATER, net.minecraft.world.level.block.Blocks.WHITE_CARPET, net.minecraft.world.level.block.Blocks.SOUL_FIRE)
			.map(net.minecraft.world.level.block.Block::defaultBlockState).toList();

	/**
	 * Rough patches of ground, every third with the bot set down on stairs, every third nothing but stairs any way round, some with water in them, and the bot led
	 * about on each by what it takes the ground to be (see bot/Ground): wherever that says it can be, it fits, it's held up, and touches
	 * nothing that hurts; and it gets about, on stairs as well, wherever the pathfinder would (see {@link #asThePathfinder}).
	 */
	static void ground(Arena a, BotPlayer bot, int patches) {
		Random random = new Random(11);
		int gone = 0, onStairs = 0, wrong = 0, steps = 0;
		List<String> refused = new ArrayList<>();
		StringBuilder first = new StringBuilder();
		for (int patch = 0; patch < patches; patch++) {
			for (int x = -9; x <= 9; x++) {
				for (int z = -9; z <= 9; z++) {
					int kind = x == 0 && z == 0 ? 0 : random.nextInt(24);
					a.fill(x, 38, z, x, 38, z, net.minecraft.world.level.block.Blocks.AIR);
					a.fill(x, 41, z, x, 44, z, net.minecraft.world.level.block.Blocks.AIR);
					a.set(x, 39, z, kind == 1 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.STONE); // a hole
					a.set(x, 40, z, kind <= 2 && kind > 0 ? net.minecraft.world.level.block.Blocks.AIR : net.minecraft.world.level.block.Blocks.STONE); // a step down
					if (patch % 3 == 2 || patch % 3 == 1 && x == 0 && z == 0) {
						a.level.setBlock(a.at(x, x == 0 && z == 0 || random.nextInt(3) > 0 ? 40 : 41, z), net.minecraft.world.level.block.Blocks.STONE_STAIRS.defaultBlockState().setValue(
								net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.from2DDataValue(random.nextInt(4))).setValue(net.minecraft.world.level.block.StairBlock.WATERLOGGED, random.nextInt(3) == 0), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
					} else if (kind >= 3 && kind < 3 + ODD.size()) {
						a.level.setBlock(a.at(x, random.nextBoolean() ? 40 : 41, z), ODD.get(kind - 3), net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
			for (BlockPos p : BlockPos.betweenClosed(a.at(-9, 40, -9), a.at(9, 41, 9))) {
				if (a.level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.OAK_FENCE)) { // (joined to what's beside it, as fences are)
					a.level.setBlock(p, net.minecraft.world.level.block.Block.updateFromNeighbourShapes(a.level.getBlockState(p), a.level, p),
							net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
				}
			}
			bot.setPos(a.origin.getX() + 0.5, 41, a.origin.getZ() + 0.5);
			List<String> bads = new ArrayList<>();
			int went = ledAbout(bot, random, 400, bads);
			steps += asThePathfinder(bot, refused);
			gone += went;
			onStairs += patch % 3 == 2 ? went : 0;
			wrong += bads.size();
			for (String bad : bads) {
				if (first.length() < 600) {
					first.append(bad).append("；");
				}
			}
		}
		right = wrong == 0 && refused.isEmpty() && onStairs > patches / 3 * 400 / 4;
		said = "试了 " + patches * 400 + " 步，走成 " + gone + " 步（满地楼梯上 " + onStairs + " 步），站不住、挤进方块、碰到伤人的或者踩进水里的 " + wrong + " 步" + (wrong > 0 ? "：" + first : "")
				+ "；寻路说能走的 " + steps + " 步，它走不成的 " + refused.size() + " 步" + (refused.isEmpty() ? "" : "：" + refused.subList(0, Math.min(5, refused.size())));
	}

	/** From where the bot stands, so many steps tried any way at all by that alone: how many of them went, and where it was wrong. */
	private static int ledAbout(BotPlayer bot, Random random, int steps, List<String> wrong) {
		int went = 0;
		var level = bot.level();
		Ground ground = new Ground(level, bot.getX(), bot.getY(), bot.getZ());
		Ground.At at = new Ground.At();
		ground.from(at, bot.getX(), bot.getY(), bot.getZ(), 0);
		double way = 0;
		for (int i = 0; i < steps; i++) {
			if (random.nextInt(6) == 0) {
				way = random.nextDouble() * 2 * Math.PI;
			}
			if (!ground.go(GameFacts.SPRINT_SPEED * Math.cos(way), GameFacts.SPRINT_SPEED * Math.sin(way), at)) {
				way = random.nextDouble() * 2 * Math.PI;
				continue;
			}
			went++;
			String bad = wrongAt(level, at);
			if (bad != null) {
				wrong.add(bad);
			}
		}
		return went;
	}

	/** What's wrong with the body being there, or null: in a block, held by nothing where it's said to stand, touching what hurts, in water. */
	private static String wrongAt(net.minecraft.server.level.ServerLevel level, Ground.At at) {
		net.minecraft.world.phys.AABB body = new net.minecraft.world.phys.AABB(at.x - 0.3, at.y, at.z - 0.3, at.x + 0.3, at.y + GameFacts.PLAYER_HEIGHT, at.z + 0.3).deflate(1e-6);
		boolean stuck = !level.noCollision(null, body), held = at.up != 0 || at.y > at.ground + 1e-4 || !level.noCollision(null, body.move(0, -0.05, 0));
		boolean hurts = BlockPos.betweenClosedStream(body).anyMatch(p -> BlockTable.dangerous(level.getBlockState(p)));
		boolean wet = level.getFluidState(BlockPos.containing(at.x, at.y + 0.01, at.z)).is(net.minecraft.tags.FluidTags.WATER);
		return !stuck && held && !hurts && !wet ? null : String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)%s%s%s%s", at.x, at.y, at.z, stuck ? " 挤进方块" : "", held ? "" : " 悬空", hurts ? " 碰到伤人的" : "", wet ? " 踩在水里" : "")
				+ BlockPos.betweenClosedStream(body.expandTowards(0, -1, 0)).map(p -> p.toShortString() + "=" + level.getBlockState(p).getBlock().getName().getString()).toList();
	}

	/**
	 * The other way about: every step on foot the pathfinder's rule has in that patch (see path/moves/OnFoot), no further down than a block,
	 * from the middle of one cell to the middle of the next, gone tick by tick by {@link Ground}. How many there were; {@code refused}:
	 * those it wouldn't take, or that came out elsewhere. (But for those past water, or what's not to be stepped on: a fight keeps out of both, and
	 * between the middles of two cells, dry both, the body may dip into a stair with water in it, or rest a corner on magma.)
	 */
	private static int asThePathfinder(BotPlayer bot, List<String> refused) {
		var level = bot.level();
		OnFoot.Around cells = new OnFoot.Around() {
			@Override
			public net.minecraft.world.level.BlockGetter level() {
				return level;
			}

			@Override
			public double floor(BlockPos c) {
				return BlockTable.water(level, c) ? Double.NaN : Foothold.floorHeight(level, c);
			}

			@Override
			public boolean passable(BlockPos c) {
				return Foothold.isPassable(level, c);
			}

			@Override
			public boolean mayDrop(double blocks, BlockPos to) {
				return blocks <= 1.001;
			}

			@Override
			public int lowest() {
				return bot.getBlockY() - 4;
			}
		};
		Foothold.Spot start = Foothold.spot(level, bot.getX(), bot.getY(), bot.getZ());
		Ground ground = new Ground(level, bot.getX(), bot.getY(), bot.getZ());
		java.util.Map<BlockPos, Double> floors = new java.util.HashMap<>(java.util.Map.of(start.cell(), start.feet()));
		java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>(List.of(start.cell()));
		OnFoot beside = new OnFoot();
		int steps = 0;
		while (!queue.isEmpty()) {
			BlockPos from = queue.poll();
			double floor = floors.get(from);
			for (int way = 0; way < 9; way++) {
				int dx = way / 3 - 1, dz = way % 3 - 1;
				BlockPos to = way == 4 || !beside.into(cells, from, floor, dx, dz) ? null : beside.to;
				if (to == null || Math.abs(to.getX() - start.cell().getX()) > 7 || Math.abs(to.getZ() - start.cell().getZ()) > 7) {
					continue;
				}
				steps++;
				double there = beside.feet, tx = to.getX() + 0.5, tz = to.getZ() + 0.5, left = Math.hypot(dx, dz), far = left;
				Ground.At at = new Ground.At().set(from.getX() + 0.5, floor, from.getZ() + 0.5, 0, floor);
				boolean goes = true;
				for (int t = 0; t < 30 && goes && (left > 1e-6 || at.y > there + 1e-3); t++) {
					double s = Math.min(GameFacts.SPRINT_SPEED, left);
					goes = ground.go(dx / far * s, dz / far * s, at);
					left = Math.hypot(tx - at.x, tz - at.z);
				}
				BlockPos least = BlockPos.min(from, to).below(), most = BlockPos.max(from, to).above(2);
				if ((!goes || left > 1e-6 || Math.abs(at.y - there) > 1e-3) && BlockPos.betweenClosedStream(least, most).allMatch(p -> BlockTable.clean(level.getBlockState(p)))) {
					refused.add(String.format(Locale.ROOT, "%s（%.2f）到 %s（%.2f）停在 %.2f, %.2f, %.2f %s", from.toShortString(), floor, to.toShortString(), there, at.x, at.y, at.z,
							BlockPos.betweenClosedStream(least, most).map(p -> p.toShortString() + "=" + level.getBlockState(p).getBlock().getName().getString()).filter(b -> !b.endsWith("=Air")).toList()));
				}
				if (floors.putIfAbsent(to, there) == null) {
					queue.add(to);
				}
			}
		}
		return steps;
	}
}
