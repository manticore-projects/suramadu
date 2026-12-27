package org.webswing.server.api.services.swinginstance;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.webswing.model.common.in.TimestampsMsgIn;
import org.webswing.server.common.util.StringUtil;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.zip.Deflater;

/**
 * Collects traffic and timing of one session and writes them as one line to the server log when the
 * session ends. It answers questions like "was it the network, the browser or the application?"
 * after the fact, without a profiler or a second run.
 *
 * <p>
 * Only sizes and times are kept, never content, and the memory per session is constant. Switch it
 * off with {@code -Dwebswing.flightRecorder=false} on the server.
 */
public final class SessionFlightRecorder {

  public static final String PROPERTY = "webswing.flightRecorder";

  private static final Logger log = LoggerFactory.getLogger(SessionFlightRecorder.class);

  // Field numbers in ServerBrowserFrameProto, AppFrameProtoOut and directdraw.proto
  private static final int FRAME_WINDOWS = 7;
  private static final int FRAME_SEND_TIMESTAMP = 16;
  private static final int WINDOW_INTERNAL_WINDOWS = 14;
  private static final int WINDOW_CONTENT = 2;
  private static final int WINDOW_DIRECT_DRAW = 3;
  private static final int CONTENT_IMAGE = 5;
  private static final int WEB_IMAGE_INSTRUCTIONS = 3;
  private static final int WEB_IMAGE_CONSTANTS = 4;
  private static final int WEB_IMAGE_FONT_FACES = 5;
  private static final int INSTRUCTION_WEB_IMAGE = 3;
  private static final int CONSTANT_IMAGE = 3;

  private final boolean enabled;
  private final LongSupplier clock;
  private final long started;

  private int connections;
  private long sentMessages;
  private long sentBytes;
  private long sentCompressed;
  private long frames;
  private long imageBytes;
  private long fontBytes;
  private long fontCompressed;
  private long receivedMessages;
  private long receivedBytes;

  private long currentSecond = -1;
  private long currentSecondBytes;
  private long activeSeconds;
  private long peakBytes;

  private final Histogram total = new Histogram();
  private final Histogram build = new Histogram();
  private final Histogram browser = new Histogram();
  private final Histogram network = new Histogram();
  private long slowestTime;

  /** Same settings as permessage-deflate: one dictionary for the whole connection. */
  private Deflater deflater;
  private byte[] buffer;
  private boolean finished;

  // set while a frame is scanned
  private long frameFonts;
  private boolean painted;

  public SessionFlightRecorder() {
    this(!"false".equalsIgnoreCase(System.getProperty(PROPERTY)), System::currentTimeMillis);
  }

  SessionFlightRecorder(boolean enabled, LongSupplier clock) {
    this.enabled = enabled;
    this.clock = clock;
    this.started = clock.getAsLong();
  }

  /** A browser has connected or reconnected. */
  public synchronized void connected() {
    if (!enabled || finished) {
      return;
    }
    connections++;
    if (deflater == null) {
      deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
      buffer = new byte[8192];
    } else {
      deflater.reset();
    }
  }

  /**
   * @param message the complete message to the browser, before the WebSocket compresses it
   * @param appFrame the encoded frame of the application inside, or null
   */
  public synchronized void sent(byte[] message, byte[] appFrame) {
    if (!enabled || finished) {
      return;
    }
    frameFonts = 0;
    painted = false;
    if (appFrame != null) {
      try {
        scanFrame(CodedInputStream.newInstance(appFrame));
      } catch (IOException e) {
        log.debug("Frame is not readable", e);
      }
    }

    long compressed = compress(message);
    sentMessages++;
    sentBytes += message.length;
    sentCompressed += compressed;
    if (painted) {
      frames++;
    }
    if (frameFonts > 0) {
      fontBytes += frameFonts;
      fontCompressed += compressed;
    }

    long second = clock.getAsLong() / 1000;
    if (second != currentSecond) {
      currentSecond = second;
      currentSecondBytes = 0;
      activeSeconds++;
    }
    currentSecondBytes += compressed;
    peakBytes = Math.max(peakBytes, currentSecondBytes);
  }

  public synchronized void received(int bytes) {
    if (enabled && !finished) {
      receivedMessages++;
      receivedBytes += bytes;
    }
  }

  /** The browser has drawn a frame and returns its timestamps together with the drawing time. */
  public synchronized void drawn(TimestampsMsgIn timestamps) {
    if (!enabled || finished || StringUtil.isEmpty(timestamps.getSendTimestamp())
        || StringUtil.isEmpty(timestamps.getStartTimestamp())
        || StringUtil.isEmpty(timestamps.getRenderingTime())) {
      return;
    }
    try {
      long now = clock.getAsLong();
      long start = Long.parseLong(timestamps.getStartTimestamp());
      long send = Long.parseLong(timestamps.getSendTimestamp());
      long drawing = Long.parseLong(timestamps.getRenderingTime());
      if (now - start > total.max) {
        slowestTime = now;
      }
      total.add(now - start);
      build.add(send - start);
      browser.add(drawing);
      network.add(now - send - drawing);
    } catch (NumberFormatException e) {
      log.debug("Timestamps are not readable", e);
    }
  }

  /** Writes the summary to the log. Further calls have no effect. */
  public synchronized void finish(String instanceId, String path, String browserName) {
    if (!enabled || finished) {
      return;
    }
    finished = true;
    if (deflater != null) {
      deflater.end();
      deflater = null;
      buffer = null;
    }
    log.info("Session summary [{}] {}", instanceId, summary(path, browserName));
  }

  String summary(String path, String browserName) {
    StringBuilder text = new StringBuilder();
    text.append("app=").append(path).append(" browser=\"").append(browserName).append('"');
    long duration = (clock.getAsLong() - started + 999) / 1000;
    text.append(" duration=").append(seconds(duration));
    text.append(" active=").append(seconds(Math.min(activeSeconds, duration)));
    text.append(" connections=").append(connections);
    text.append(" | sent: messages=").append(sentMessages).append(" frames=").append(frames);
    text.append(" raw=").append(size(sentBytes));
    text.append(" compressed=").append(size(sentCompressed));
    text.append(" peak=").append(size(peakBytes)).append("/s");
    text.append(" | drawing: raw=").append(size(sentBytes - fontBytes - imageBytes));
    text.append(" images: raw=").append(size(imageBytes));
    text.append(" fonts: raw=").append(size(fontBytes));
    text.append(" compressed=").append(size(fontCompressed));
    text.append(" | received: messages=").append(receivedMessages);
    text.append(" raw=").append(size(receivedBytes));
    text.append(" | ms (median/p95/max): total=").append(total).append(" build=").append(build);
    text.append(" network=").append(network).append(" browser=").append(browser);
    if (slowestTime > 0) {
      text.append(" slowest at ")
          .append(LocalTime.ofInstant(Instant.ofEpochMilli(slowestTime), ZoneId.systemDefault())
              .truncatedTo(ChronoUnit.SECONDS));
    }
    return text.toString();
  }

  private long compress(byte[] message) {
    if (deflater == null) {
      return message.length;
    }
    deflater.setInput(message);
    long result = 0;
    int n;
    do {
      n = deflater.deflate(buffer, 0, buffer.length, Deflater.SYNC_FLUSH);
      result += n;
    } while (n == buffer.length);
    return Math.max(0, result - 4); // the end marker of the flush is not transmitted
  }

  // ─── What is in a frame ─────────────────────────────────────────────

  private void scanFrame(CodedInputStream in) throws IOException {
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      switch (WireFormat.getTagFieldNumber(tag)) {
        case FRAME_WINDOWS -> nested(in, this::scanWindow);
        case FRAME_SEND_TIMESTAMP -> {
          painted = true;
          in.skipField(tag);
        }
        default -> in.skipField(tag);
      }
    }
  }

  private void scanWindow(CodedInputStream in) throws IOException {
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      switch (WireFormat.getTagFieldNumber(tag)) {
        case WINDOW_CONTENT -> nested(in, content -> scanImage(content, CONTENT_IMAGE));
        case WINDOW_DIRECT_DRAW -> nested(in, this::scanDirectDraw);
        case WINDOW_INTERNAL_WINDOWS -> nested(in, this::scanWindow);
        default -> in.skipField(tag);
      }
    }
  }

  private void scanDirectDraw(CodedInputStream in) throws IOException {
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      switch (WireFormat.getTagFieldNumber(tag)) {
        case WEB_IMAGE_INSTRUCTIONS -> nested(in, this::scanInstruction);
        case WEB_IMAGE_CONSTANTS -> nested(in, constant -> scanImage(constant, CONSTANT_IMAGE));
        case WEB_IMAGE_FONT_FACES -> frameFonts += skipBytes(in);
        default -> in.skipField(tag);
      }
    }
  }

  /** Swing paints into nested images, so fonts and pictures are usually one level deeper. */
  private void scanInstruction(CodedInputStream in) throws IOException {
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      if (WireFormat.getTagFieldNumber(tag) == INSTRUCTION_WEB_IMAGE) {
        nested(in, this::scanDirectDraw);
      } else {
        in.skipField(tag);
      }
    }
  }

  private void scanImage(CodedInputStream in, int imageField) throws IOException {
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      if (WireFormat.getTagFieldNumber(tag) == imageField) {
        imageBytes += skipBytes(in);
      } else {
        in.skipField(tag);
      }
    }
  }

  private static int skipBytes(CodedInputStream in) throws IOException {
    int length = in.readRawVarint32();
    in.skipRawBytes(length);
    return length;
  }

  @FunctionalInterface
  private interface Scanner {
    void scan(CodedInputStream in) throws IOException;
  }

  private static void nested(CodedInputStream in, Scanner scanner) throws IOException {
    int limit = in.pushLimit(in.readRawVarint32());
    scanner.scan(in);
    in.popLimit(limit);
  }

  // ─── Output ─────────────────────────────────────────────────────────

  private static String seconds(long value) {
    Duration d = Duration.ofSeconds(value);
    return value >= 3600
        ? String.format("%dh%02dm%02ds", d.toHours(), d.toMinutesPart(), d.toSecondsPart())
        : String.format("%dm%02ds", d.toMinutes(), d.toSecondsPart());
  }

  private static String size(long bytes) {
    return bytes < 10_000_000 ? String.format(Locale.ROOT, "%.1fKB", bytes / 1000d)
        : String.format(Locale.ROOT, "%.1fMB", bytes / 1_000_000d);
  }

  /**
   * Distribution of times in ms with constant memory: exact below 32 ms, then 16 steps for each
   * doubling, so a percentile is at most 6 % off.
   */
  static final class Histogram {
    private static final int EXACT = 32;
    private static final int STEPS = 16;

    private final int[] counts = new int[EXACT + STEPS * 26];
    private long count;
    private long max;

    void add(long value) {
      long v = Math.max(0, Math.min(value, Integer.MAX_VALUE)); // clocks can jump
      counts[index((int) v)]++;
      count++;
      max = Math.max(max, v);
    }

    long percentile(int percent) {
      long rank = Math.max(1, (count * percent + 99) / 100);
      long seen = 0;
      for (int i = 0; i < counts.length; i++) {
        seen += counts[i];
        if (seen >= rank) {
          return Math.min(max, upperBound(i));
        }
      }
      return max;
    }

    private static int index(int value) {
      if (value < EXACT) {
        return value;
      }
      int shift = 27 - Integer.numberOfLeadingZeros(value); // 1 for 32..63, 2 for 64..127 ..
      return EXACT + (shift - 1) * STEPS + (value >> shift) - STEPS;
    }

    private static long upperBound(int index) {
      if (index < EXACT) {
        return index;
      }
      int shift = (index - EXACT) / STEPS + 1;
      long step = (index - EXACT) % STEPS + STEPS;
      return ((step + 1) << shift) - 1;
    }

    @Override
    public String toString() {
      return count == 0 ? "-" : percentile(50) + "/" + percentile(95) + "/" + max;
    }
  }
}
