package org.webswing.server.api.services.websocket.wire;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WireConnectionTest {

  private final WireTimestamps timestamps = new WireTimestamps();
  private final WireCodec browserWriter = WireCodec.fromBrowser(true, timestamps);
  private final WireCodec browserReader = WireCodec.toBrowser(false, timestamps);

  private WireNode input(Object... fields) {
    WireNode event = node("KeyboardEventMsgInProto", fields);
    WireNode events = node("InputEventMsgInProto", "key", event);
    return node("BrowserToServerFrameMsgInProto", "appFrameMsgIn",
        node("AppFrameMsgInProto", "events", List.of(events)));
  }

  private static WireNode node(String message, Object... fields) {
    WireNode node = new WireNode(WireSchema.message(message));
    for (int i = 0; i < fields.length; i += 2) {
      node.set((String) fields[i], fields[i + 1]);
    }
    return node;
  }

  @Test
  void repeatedMessagesCostNextToNothing() throws IOException {
    WireConnection server = new WireConnection();
    int size = 0;
    for (int i = 0; i < 200; i++) {
      WireNode key = input("type", i % 2, "character", 97, "keycode", 65, "alt", 0);
      byte[] wire = browserWriter.write(List.of(key));
      assertArrayEquals(key.toProtobuf(), server.read(wire).get(0));
      size += wire.length;
    }
    assertTrue(size < 300, size + " bytes");
  }

  @Test
  void severalMessagesInOne() throws IOException {
    WireNode a = input("type", 1, "character", -5);
    WireNode b = input("type", 2, "character", Integer.MIN_VALUE, "keycode", Integer.MAX_VALUE);
    List<byte[]> read = new WireConnection().read(browserWriter.write(List.of(a, b, a)));
    assertEquals(3, read.size());
    assertArrayEquals(b.toProtobuf(), read.get(1));
    assertArrayEquals(a.toProtobuf(), read.get(2));
  }

  @Test
  void anyText() throws IOException {
    WireConnection server = new WireConnection();
    String longText = "Bilanzierung nach IFRS 9 \u2014 ".repeat(5000);
    for (String text : List.of("", "a", "Zürich \u0E2D\u0E38\u0E14\u0E23 \uD83D\uDE00", "a\0b\0",
        "\0", longText, "", "a")) {
      WireNode paste = node("BrowserToServerFrameMsgInProto", "appFrameMsgIn",
          node("AppFrameMsgInProto", "paste", node("PasteEventMsgInProto", "text", text)));
      assertArrayEquals(paste.toProtobuf(),
          server.read(browserWriter.write(List.of(paste))).get(0));
    }
  }

  @Test
  void timestampsStayOnTheServer() throws IOException {
    WireConnection server = new WireConnection();
    WireNode frame =
        node("ServerToBrowserFrameMsgOutProto", "appFrameMsgOut", node("AppFrameMsgOutProto",
            "startTimestamp", "1700000000001", "sendTimestamp", "1700000000002"));
    byte[] first = server.write(frame.toProtobuf());
    WireNode received = (WireNode) browserReader.read(first).get(0).get("appFrameMsgOut");
    assertEquals("#1", received.get("sendTimestamp"));

    WireNode answer =
        node("BrowserToServerFrameMsgInProto", "timestamps", List.of(node("TimestampsMsgInProto",
            "startTimestamp", "#", "sendTimestamp", "#1", "renderingTime", "7")));
    WireNode message =
        WireNode.parse(answer.message, server.read(browserWriter.write(List.of(answer))).get(0));
    WireNode read = (WireNode) WireNode.list(message.get("timestamps")).get(0);
    assertEquals("1700000000001", read.get("startTimestamp"));
    assertEquals("1700000000002", read.get("sendTimestamp"));
    assertEquals("7", read.get("renderingTime"));
  }

  @Test
  void animationIsNotPredicted() throws IOException {
    long[] now = {0};
    WireConnection server = new WireConnection(() -> now[0]);
    Random random = new Random(1);
    int plain = 0;
    for (int i = 0; i < 300; i++) {
      byte[] frame = frame(random, i < 200 ? 2000 : 20); // then it gets quiet
      byte[] wire = server.write(frame);
      Object read = browserReader.read(wire).get(0);
      assertArrayEquals(withoutTime(frame), withoutTime(((WireNode) read).toProtobuf()));
      if (i >= 10 && i < 200 && wire.length > frame.length / 2) {
        plain++;
      }
      now[0] += 33;
    }
    assertTrue(plain >= 188, plain + " of 190 plain");
    byte[] quiet = frame(random, 0);
    assertTrue(server.write(quiet).length < quiet.length / 2);
  }

  /** Points nobody can guess. */
  private static byte[] frame(Random random, int points) {
    List<Object> values = random.ints(points).boxed().map(Object.class::cast).toList();
    WireNode constant =
        node("DrawConstantProto", "id", 1, "points", node("PointsProto", "points", values));
    WireNode instruction = node("DrawInstructionProto", "inst", 5, "args", List.of(1));
    WireNode image = node("WebImageProto", "width", 1, "height", 1, "instructions",
        List.of(instruction), "constants", List.of(constant));
    WireNode window = node("WindowMsgOutProto", "id", "1", "directDraw", image);
    return node("ServerToBrowserFrameMsgOutProto", "appFrameMsgOut",
        node("AppFrameMsgOutProto", "windows", List.of(window), "startTimestamp", "1700000000001",
            "sendTimestamp", "1700000000002"))
        .toProtobuf();
  }

  private static byte[] withoutTime(byte[] frame) throws IOException {
    WireNode message = WireNode.parse(WireSchema.message("ServerToBrowserFrameMsgOutProto"), frame);
    WireNode content = (WireNode) message.get("appFrameMsgOut");
    content.set("startTimestamp", null);
    content.set("sendTimestamp", null);
    return message.toProtobuf();
  }

  @Test
  void picturesKeepEveryPixel() throws IOException {
    Random random = new Random(1);
    for (int type : new int[] {BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB}) {
      BufferedImage image = new BufferedImage(60, 40, type);
      for (int round = 0; round < 3; round++) { // the later ones resemble the first
        for (int i = 0; i < 200; i++) {
          image.setRGB(random.nextInt(60), random.nextInt(40), random.nextInt());
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        WireImage pixels = WireImage.fromPng(png.toByteArray());
        assertArrayEquals(image.getRGB(0, 0, 60, 40, null, 0, 60), pixels.pixels);

        WireNode drawing = node("WebImageProto", "width", 60, "height", 40, "constants",
            List.of(node("DrawConstantProto", "id", 1 + round, "image",
                node("ImageProto", "data", png.toByteArray()))));
        WireNode window = node("WindowMsgOutProto", "id", "w", "directDraw", drawing);
        WireNode frame = node("ServerToBrowserFrameMsgOutProto", "appFrameMsgOut",
            node("AppFrameMsgOutProto", "windows", List.of(window)));
        byte[] wire = connection.write(frame.toProtobuf());
        WireNode read = (WireNode) browserReader.read(wire).get(0).get("appFrameMsgOut");
        read = (WireNode) ((WireNode) WireNode.list(read.get("windows")).get(0)).get("directDraw");
        read = (WireNode) ((WireNode) WireNode.list(read.get("constants")).get(0)).get("image");
        assertArrayEquals(pixels.pixels, ((WireImage) read.get("data")).pixels);
      }
    }
  }

  private final WireConnection connection = new WireConnection();

  @Test
  void largePhotoStaysPng() throws IOException {
    BufferedImage image = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(2);
    for (int i = 0; i < 400 * 300; i++) {
      image.setRGB(i % 400, i / 400, random.nextInt());
    }
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(image, "png", png);
    byte[] repacked = WireImage.fromPng(png.toByteArray()).png;
    BufferedImage read = ImageIO.read(new java.io.ByteArrayInputStream(repacked));
    assertArrayEquals(image.getRGB(0, 0, 400, 300, null, 0, 400),
        read.getRGB(0, 0, 400, 300, null, 0, 400));
  }

  @Test
  void damagedMessagesAreNoticedQuickly() throws IOException {
    int unnoticed = 0;
    for (int round = 0; round < 200; round++) {
      Random random = new Random(round);
      WireCodec writer = WireCodec.fromBrowser(true, timestamps);
      WireConnection server = new WireConnection();
      server.read(writer.write(List.of(input("type", 1, "character", 100))));
      byte[] damaged = writer.write(List.of(input("type", 2, "character", 4711, "keycode", 12)));
      damaged[random.nextInt(damaged.length)] ^= (byte) (1 + random.nextInt(255));
      try {
        server.read(damaged);
        for (int i = 0; i < 6; i++) {
          server.read(writer.write(List.of(input("type", 1, "character", i))));
        }
        unnoticed++;
      } catch (IOException e) {
        // expected
      }
    }
    assertTrue(unnoticed <= 1, unnoticed + " of 200");
  }

  @Test
  void manipulatedMessagesDoNotExhaustTheServer() {
    Random random = new Random(3);
    long start = System.nanoTime();
    for (int i = 0; i < 2000; i++) {
      byte[] noise = new byte[random.nextInt(200)];
      random.nextBytes(noise);
      if (i % 4 == 0) {
        java.util.Arrays.fill(noise, (byte) i);
      }
      try {
        new WireConnectionReader().read(noise);
      } catch (IOException e) {
        // any other exception fails the test
      }
    }
    assertTrue(System.nanoTime() - start < 60_000_000_000L);
    assertThrows(IOException.class, () -> new WireConnection().write(new byte[] {1, 2, 3}));
  }

  /** A connection whose reader starts afresh. */
  private static final class WireConnectionReader {
    private final WireConnection connection = new WireConnection();

    List<byte[]> read(byte[] bytes) throws IOException {
      return connection.read(bytes);
    }
  }
}
