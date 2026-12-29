package com.vale.helperbot.test;

import com.vale.helperbot.bot.BotPlayer;
import com.vale.helperbot.bot.BotTask;
import com.vale.helperbot.bot.Ground;
import com.vale.helperbot.game.Attacks;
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
	 * nothing that hurts; and it gets about, on stairs as well.
	 */
	static void ground(Arena a, BotPlayer bot, int patches) {
		Random random = new Random(11);
		int gone = 0, onStairs = 0, wrong = 0;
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
			bot.setPos(a.origin.getX() + 0.5, 41, a.origin.getZ() + 0.5);
			List<String> bads = new ArrayList<>();
			int went = ledAbout(bot, random, 400, bads);
			gone += went;
			onStairs += patch % 3 == 2 ? went : 0;
			wrong += bads.size();
			for (String bad : bads) {
				if (first.length() < 600) {
					first.append(bad).append("；");
				}
			}
		}
		right = wrong == 0 && onStairs > patches / 3 * 400 / 4;
		said = "试了 " + patches * 400 + " 步，走成 " + gone + " 步（满地楼梯上 " + onStairs + " 步），站不住、挤进方块、碰到伤人的或者踩进水里的 " + wrong + " 步" + (wrong > 0 ? "：" + first : "");
	}

	/** From where the bot stands, so many steps tried any way at all by that alone: how many of them went, and where it was wrong. */
	private static int ledAbout(BotPlayer bot, Random random, int steps, List<String> wrong) {
		int went = 0;
		var level = bot.level();
		Ground ground = new Ground(level, com.vale.helperbot.path.Foothold.spot(level, bot.getX(), bot.getY(), bot.getZ()));
		double x = bot.getX(), y = bot.getY(), z = bot.getZ(), way = 0;
		for (int i = 0; i < steps; i++) {
			if (random.nextInt(6) == 0) {
				way = random.nextDouble() * 2 * Math.PI;
			}
			double nx = x + com.vale.helperbot.rules.GameFacts.SPRINT_SPEED * Math.cos(way), nz = z + com.vale.helperbot.rules.GameFacts.SPRINT_SPEED * Math.sin(way), h = ground.at(nx, nz, y);
			if (Double.isNaN(h)) {
				way = random.nextDouble() * 2 * Math.PI;
				continue;
			}
			went++;
			x = nx;
			y = h;
			z = nz;
			net.minecraft.world.phys.AABB body = new net.minecraft.world.phys.AABB(x - 0.3, y, z - 0.3, x + 0.3, y + com.vale.helperbot.rules.GameFacts.PLAYER_HEIGHT, z + 0.3).deflate(1e-4);
			boolean stuck = !level.noCollision(null, body), held = !level.noCollision(null, body.move(0, -0.05, 0));
			boolean hurts = net.minecraft.core.BlockPos.betweenClosedStream(body).anyMatch(p -> com.vale.helperbot.path.BlockTable.dangerous(level.getBlockState(p)));
			boolean wet = level.getFluidState(net.minecraft.core.BlockPos.containing(x, y + 0.01, z)).is(net.minecraft.tags.FluidTags.WATER);
			if (stuck || !held || hurts || wet) {
				wrong.add(String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)%s%s%s%s", x, y, z, stuck ? " 挤进方块" : "", held ? "" : " 悬空", hurts ? " 碰到伤人的" : "", wet ? " 踩在水里" : "")
						+ net.minecraft.core.BlockPos.betweenClosedStream(body.expandTowards(0, -1, 0)).map(p -> p.toShortString() + "=" + level.getBlockState(p).getBlock().getName().getString()).toList());
			}
		}
		return went;
	}
}
