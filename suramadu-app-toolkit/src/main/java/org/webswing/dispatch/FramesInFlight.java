package org.webswing.dispatch;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Decides whether another frame can be sent before the browser has drawn the ones before it.
 *
 * <p>
 * Waiting for every single frame allows one frame per round trip: enough in a local network, but
 * only five per second between two continents. So on a distant line several frames are on their way
 * at the same time, as many as fit into one round trip. When frames need noticeably longer than the
 * shortest round trip, they are waiting in a queue somewhere: the line or the browser is too slow,
 * and fewer frames are sent. More would only make the user see the past.
 *
 * <p>
 * Where the round trip is shorter than the time between two frames, there is only one, as before.
 * Not thread safe.
 */
class FramesInFlight {

  /** The shortest round trip is forgotten after one to two of these. */
  private static final long MEMORY = 10_000;
  private static final long MIN_DELAY = 50;
  /** After too many frames, wait before trying more again. */
  private static final long CAUTION = 2000;

  private final int max;
  private final int frameInterval;
  /** When the frames on their way were sent, oldest first. */
  private final Deque<Long> sent = new ArrayDeque<>();
  private int limit = 1;

  private long shortest = Long.MAX_VALUE;
  private long shortestBefore = Long.MAX_VALUE;
  private long memoryStart;
  /** Frames sent before these times don't show the effect of the last change yet. */
  private long mayGrow;
  private long mayShrink;
  private boolean wasTooMany;

  /**
   * @param max 1 to wait for each frame
   * @param frameInterval milliseconds between two frames, at least
   */
  FramesInFlight(int max, int frameInterval) {
    this.max = Math.max(1, max);
    this.frameInterval = Math.max(1, frameInterval);
  }

  boolean isFull() {
    return sent.size() >= limit;
  }

  int limit() {
    return limit;
  }

  void sent(long now) {
    sent.add(now);
  }

  /** The browser is ready for another frame. It doesn't say which one it has drawn. */
  void acknowledged() {
    if (max == 1) {
      sent.clear();
    } else {
      sent.poll();
    }
  }

  /**
   * @param sentAt which frame has been drawn; all frames before it have been, too, or are lost
   * @param drawing how long the browser had the frame, including the wait for others
   */
  void drawn(long sentAt, long drawing, long now) {
    while (!sent.isEmpty() && sent.peek() <= sentAt) {
      sent.poll();
    }
    long roundTrip = now - sentAt;
    if (max == 1 || drawing < 0 || roundTrip < drawing) {
      return;
    }
    if (now - memoryStart > MEMORY) {
      memoryStart = now;
      shortestBefore = shortest;
      shortest = Long.MAX_VALUE;
    }
    shortest = Math.min(shortest, roundTrip - drawing);
    long distance = Math.min(shortest, shortestBefore);

    int useful = (int) Math.min(max, 1 + distance / frameInterval);
    if (roundTrip > distance + Math.max(MIN_DELAY, distance / 4)) {
      if (sentAt >= mayShrink && limit > 1) {
        limit /= 2;
        mayShrink = now;
        mayGrow = now + CAUTION;
        wasTooMany = true;
      }
    } else if (sentAt >= mayGrow && limit < useful) {
      limit++;
      if (wasTooMany) {
        mayGrow = now; // once per round trip
      }
    }
    limit = Math.min(limit, useful);
  }

  /** The browser has gone or doesn't answer. */
  void reset() {
    sent.clear();
    limit = 1;
    wasTooMany = false;
    mayGrow = 0;
  }
}
