package org.webswing.server.api.services.websocket.wire;

/**
 * Remembers the timestamps of the frames sent, so they needn't travel to the browser and back. The
 * browser only says which frame it has drawn.
 */
final class WireTimestamps {

  private static final int KEPT = 1024;

  private final Object[] start = new Object[KEPT];
  private final Object[] send = new Object[KEPT];
  private int frames;

  synchronized void sent(Object startTimestamp, Object sendTimestamp) {
    frames++;
    start[frames % KEPT] = startTimestamp;
    send[frames % KEPT] = sendTimestamp;
  }

  synchronized Object start(int frame) {
    return isKept(frame) ? start[frame % KEPT] : null;
  }

  synchronized Object send(int frame) {
    return isKept(frame) ? send[frame % KEPT] : null;
  }

  private boolean isKept(int frame) {
    return frame > 0 && frame <= frames && frame > frames - KEPT;
  }
}
