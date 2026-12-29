package com.vale.helperbot.path;

/**
 * A possible step, with the sum of what's done in it (see moves/Recipe). {@code cost} is what the search
 * minimises: real time, plus preferences (dig less in safe mode, avoid risky breaks, a block used up).
 * {@code ticks} is just the real time it takes, which is what air is charged with: preferences mustn't use
 * up air that isn't really used (it made the bot think it couldn't get back up when it could).
 *
 * @param floor   the feet's height where it ends
 * @param inPlace how much of its time is spent where it sets off, before it goes anywhere
 * @param breath  what it has by then
 * @param hurt    health it takes, landing
 * @param after   the world once it's done: what it digs dug, what it lays laid
 */
public record Candidate(PathStep step, double floor, double cost, double ticks, double inPlace, double breath, int hurt, AfterRoute after) {
}
