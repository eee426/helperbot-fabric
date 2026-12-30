package com.vale.helperbot.test;

import java.util.List;
import java.util.stream.Stream;

/**
 * All the test scenes, one file for each kind. Each scene builds its own little world on the superflat plains (see {@link Arena}:
 * surface at y=41, solid stone below y=37) and checks one thing the bot got wrong before, or one
 * basic thing it must keep doing right. Ids follow docs/tests/REGRESSION_TESTS.md; how to add one is in docs/tests/SCENES.md.
 */
public final class Scenarios {
	private Scenarios() {
	}

	public static List<Scenario> all() {
		return Stream.of(
				WalkScenes.all(),
				NoWayScenes.all(),
				KernelScenes.all(),
				SwimScenes.all(),
				DiveScenes.all(),
				DigScenes.all(),
				TaskScenes.all(),
				HuntScenes.all(),
				FightScenes.all(),
				RuleScenes.all()
		).flatMap(List::stream).toList();
	}
}
