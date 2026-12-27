package org.webswing.server.api.services.websocket.wire;

import java.util.function.LongSupplier;

/**
 * Decides which messages are worth predicting. That takes the server and the browser much longer
 * than deflate: nothing to notice for an office application, but an animation, which repaints the
 * window all the time, would come to a halt. So there is a limited budget, which fills up again
 * with time. When it is used up, messages are sent as deflated Protobuf until it gets quieter.
 */
final class WireBudget {

  /** Enough for a few complete repaints of a large window in a row. */
  private static final double CAPACITY = 128_000;
  private static final double REFILL_PER_MS = 100;
  /** Bytes which were not predictable take the longest. */
  private static final int COST_OF_OUTPUT = 10;
  /** Keeps the budget empty as long as an animation runs. */
  private static final double COST_OF_PLAIN = 0.25;

  private final LongSupplier clock;
  private long last;
  private double available = CAPACITY;

  /** @param clock milliseconds */
  WireBudget(LongSupplier clock) {
    this.clock = clock;
    this.last = clock.getAsLong();
  }

  boolean isAffordable(long effort) {
    long now = clock.getAsLong();
    available = Math.min(CAPACITY, available + Math.max(0, now - last) * REFILL_PER_MS);
    last = now;
    return effort * 2 <= available;
  }

  void predicted(long effort, int output) {
    spend(effort + (double) output * COST_OF_OUTPUT);
  }

  void plain(long effort) {
    spend(effort * COST_OF_PLAIN);
  }

  private void spend(double cost) {
    available = Math.max(0, available - cost);
  }
}
