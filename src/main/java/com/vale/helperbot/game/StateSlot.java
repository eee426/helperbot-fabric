package com.vale.helperbot.game;

/**
 * A block state's place in the pathfinder's table of what it asks of states (see path/BlockTable),
 * kept on the state itself by game/mixin/BlockStateSlotMixin: finding it by asking the game
 * (Block#getId) is a hash lookup, and the pathfinder asks hundreds of millions of times a search.
 */
public interface StateSlot {
	int helperbot$slot();

	void helperbot$setSlot(int slot);
}
