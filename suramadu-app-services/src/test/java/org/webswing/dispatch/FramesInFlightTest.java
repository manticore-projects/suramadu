package org.webswing.dispatch;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FramesInFlightTest {

  private static final int INTERVAL = 33;

  /** Result of ten seconds with something new to draw all the time. */
  private record Result(double framesPerSecond, long longestRoundTrip) {}

  /**
   * @param distance round trip without any load, ms
   * @param line how long each frame occupies the line, ms
   * @param browser how long the browser draws, ms
   */
  private static Result simulate(FramesInFlight frames, long start, int distance, int line,
      int browser) {
    Deque<long[]> onTheirWay = new ArrayDeque<>(); // sent, time in the browser, back again
    long lineFree = 0;
    long browserFree = 0;
    int drawn = 0;
    long longest = 0;
    for (long now = start; now < start + 12_000; now++) {
      while (!onTheirWay.isEmpty() && onTheirWay.peek()[2] <= now) {
        long[] frame = onTheirWay.poll();
        frames.acknowledged();
        frames.drawn(frame[0], frame[1], now);
        if (now - start > 2000) { // it needs a moment to find out
          drawn++;
          longest = Math.max(longest, now - frame[0]);
        }
      }
      if (now % INTERVAL == 0 && !frames.isFull()) {
        frames.sent(now);
        lineFree = Math.max(lineFree, now) + line;
        long received = lineFree + distance / 2;
        browserFree = Math.max(browserFree, received) + browser;
        onTheirWay.add(new long[] {now, browserFree - received, browserFree + distance / 2});
      }
    }
    onTheirWay.forEach(frame -> frames.acknowledged());
    return new Result(drawn / 10.0, longest);
  }

  @Test
  void sendsOneFrameAtATimeInALocalNetwork() {
    FramesInFlight frames = new FramesInFlight(8, INTERVAL);
    simulate(frames, 0, 5, 1, 2);
    assertEquals(1, frames.limit());
  }

  @Test
  void fillsADistantLine() {
    double before = simulate(new FramesInFlight(1, INTERVAL), 0, 207, 1, 1).framesPerSecond;
    Result now = simulate(new FramesInFlight(8, INTERVAL), 0, 207, 1, 1);
    assertTrue(before < 5, "" + before);
    assertTrue(now.framesPerSecond > 24, now.toString());
    assertTrue(now.longestRoundTrip < 220, now.toString());
  }

  @Test
  void doesNotPileUpFramesOnASlowLine() {
    Result now = simulate(new FramesInFlight(8, INTERVAL), 0, 200, 100, 1);
    assertTrue(now.longestRoundTrip < 500, now.toString());
  }

  @Test
  void doesNotPileUpFramesInASlowBrowser() {
    Result now = simulate(new FramesInFlight(8, INTERVAL), 0, 5, 1, 200);
    assertTrue(now.longestRoundTrip < 250, now.toString());
  }

  @Test
  void adaptsWhenTheLineChanges() {
    FramesInFlight frames = new FramesInFlight(8, INTERVAL);
    simulate(frames, 0, 207, 1, 1);
    assertTrue(frames.limit() >= 6, "" + frames.limit());
    simulate(frames, 20_000, 207, 150, 1);
    assertTrue(frames.limit() <= 3, "" + frames.limit());
    simulate(frames, 40_000, 207, 1, 1);
    assertTrue(frames.limit() >= 6, "" + frames.limit());
    simulate(frames, 60_000, 5, 1, 1);
    simulate(frames, 80_000, 5, 1, 1);
    assertEquals(1, frames.limit());
  }

  @Test
  void anyAcknowledgementIsEnoughWhenLimitedToOne() {
    FramesInFlight frames = new FramesInFlight(1, INTERVAL);
    frames.sent(0);
    frames.sent(1);
    assertTrue(frames.isFull());
    frames.acknowledged();
    assertFalse(frames.isFull());
  }

  @Test
  void aLostAcknowledgementIsMadeUpForByTheNext() {
    FramesInFlight frames = new FramesInFlight(8, INTERVAL);
    frames.sent(0);
    frames.sent(40);
    frames.drawn(45, 1, 250);
    assertFalse(frames.isFull());
    frames.acknowledged(); // one too many
    assertFalse(frames.isFull());
  }
}
