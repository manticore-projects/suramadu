package org.webswing.server.api.services.swinginstance;

import com.google.protobuf.CodedOutputStream;
import org.junit.jupiter.api.Test;
import org.webswing.model.common.in.TimestampsMsgIn;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionFlightRecorderTest {

  private long now = 1_000_000;
  private final SessionFlightRecorder recorder = new SessionFlightRecorder(true, () -> now);

  @FunctionalInterface
  private interface Fields {
    void write(CodedOutputStream out) throws IOException;
  }

  private static byte[] message(Fields fields) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    CodedOutputStream out = CodedOutputStream.newInstance(bytes);
    fields.write(out);
    out.flush();
    return bytes.toByteArray();
  }

  @Test
  void separatesFontsAndImagesFromDrawing() throws IOException {
    byte[] font = message(o -> o.writeByteArray(2, new byte[50_000]));
    byte[] image = message(o -> o.writeByteArray(1, new byte[20_000]));
    byte[] constant = message(o -> o.writeByteArray(3, image));
    byte[] nested = message(o -> {
      o.writeByteArray(4, constant);
      o.writeByteArray(5, font);
    });
    byte[] instruction = message(o -> o.writeByteArray(3, nested));
    byte[] directDraw = message(o -> o.writeByteArray(3, instruction));
    byte[] inner = message(o -> o.writeByteArray(3, directDraw));
    byte[] window = message(o -> o.writeByteArray(14, inner));
    byte[] frame = message(o -> {
      o.writeByteArray(7, window);
      o.writeString(16, "123");
    });

    recorder.connected();
    recorder.sent(frame, frame);
    String text = recorder.summary("/x", "Firefox");
    assertTrue(text.contains("frames=1 raw=70.0KB"), text);
    assertTrue(text.contains("images: raw=20.0KB fonts: raw=50.0KB"), text);
  }

  @Test
  void repeatedFrameIsCompressedAcrossMessages() {
    byte[] random = new byte[2000];
    new java.util.Random(1).nextBytes(random);
    recorder.connected();
    for (int i = 0; i < 100; i++) {
      recorder.sent(random, null);
    }
    String text = recorder.summary("/x", "Firefox");
    assertTrue(text.matches(".* raw=200\\.0KB compressed=[2-5]\\..*"), text);
  }

  @Test
  void unreadableFrameIsCountedAndDoesNotFail() {
    recorder.connected();
    recorder.sent(new byte[100], new byte[] {58, 127, 1});
    assertTrue(recorder.summary("/x", "Firefox").contains("messages=1 frames=0"));
  }

  @Test
  void splitsTheTimeOfAFrame() {
    TimestampsMsgIn t = new TimestampsMsgIn();
    t.setStartTimestamp("" + (now - 60));
    t.setSendTimestamp("" + (now - 50));
    t.setRenderingTime("20");
    recorder.drawn(t);
    recorder.drawn(new TimestampsMsgIn()); // a ping only
    String text = recorder.summary("/x", "Firefox");
    assertTrue(text.contains("total=60/60/60 build=10/10/10 network=30/30/30 browser=20/20/20"),
        text);
  }

  @Test
  void percentilesAreAtMostSixPercentOff() {
    SessionFlightRecorder.Histogram h = new SessionFlightRecorder.Histogram();
    for (int i = 1; i <= 100_000; i++) {
      h.add(i);
    }
    for (int p : new int[] {1, 50, 95, 99}) {
      double expected = p * 1000d;
      assertEquals(expected, h.percentile(p), expected * 0.0625);
    }
    h.add(Long.MAX_VALUE);
    h.add(-5);
    assertTrue(h.toString().endsWith("/" + Integer.MAX_VALUE));
  }

  @Test
  void disabledRecorderDoesNothing() {
    SessionFlightRecorder off = new SessionFlightRecorder(false, () -> now);
    off.connected();
    off.sent(new byte[10], new byte[10]);
    off.received(10);
    off.finish("i", "/x", null);
    assertTrue(off.summary("/x", null).contains("connections=0"));
  }
}
