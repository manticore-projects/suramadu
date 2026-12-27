package org.webswing.server.api.services.websocket.wire;

import org.junit.jupiter.api.Test;
import org.webswing.server.api.services.websocket.wire.WireSchema.Message;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code golden.bin} holds messages of a recorded session, each as Protobuf and in Suramadu's own
 * format. This test and {@code npm run wire-test} have to read what goes to the browser, and to
 * reproduce what comes from it byte for byte. That proves that all implementations are still the
 * same. Messages to the browser can contain deflated data, whose bytes depend on the zlib of the
 * operating system. So they are read instead of compared; each has a checksum of its values.
 *
 * <p>
 * After a deliberate change of the format, renew the file with
 * {@code -Dwire.golden.update=<path of golden.bin>}.
 */
class WireGoldenTest {

  private record Entry(boolean toBrowser, byte[] protobuf, byte[] wire) {}

  private static List<Entry> load() throws IOException {
    List<Entry> result = new ArrayList<>();
    try (InputStream file = WireGoldenTest.class.getResourceAsStream("golden.bin");
        DataInputStream in = new DataInputStream(file)) {
      for (int count = in.readInt(); count > 0; count--) {
        result.add(new Entry(in.readByte() == 0, in.readNBytes(in.readInt()),
            in.readNBytes(in.readInt())));
      }
    }
    return result;
  }

  private static WireNode single(List<WireNode> messages) {
    assertEquals(1, messages.size());
    return messages.get(0);
  }

  @Test
  void reproducesTheRecordedSession() throws IOException {
    Message toBrowser = WireSchema.message("ServerToBrowserFrameMsgOutProto");
    Message fromBrowser = WireSchema.message("BrowserToServerFrameMsgInProto");
    WireTimestamps timestamps = new WireTimestamps();
    WireCodec serverWriter = WireCodec.toBrowser(true, timestamps);
    WireCodec browserReader = WireCodec.toBrowser(false, timestamps);
    WireCodec recordingReader = WireCodec.toBrowser(false, timestamps);
    WireCodec browserWriter = WireCodec.fromBrowser(true, timestamps);
    WireCodec serverReader = WireCodec.fromBrowser(false, timestamps);

    String update = System.getProperty("wire.golden.update");
    List<Entry> written = new ArrayList<>();
    int number = 0;
    for (Entry entry : load()) {
      number++;
      byte[] wire;
      if (entry.toBrowser) {
        // some of them plain, in between the others
        boolean plain = number % 7 == 0;
        wire = serverWriter.write(List.of(WireNode.parse(toBrowser, entry.protobuf)), plain);
        WireNode read = single(browserReader.read(wire));
        if (update == null) {
          WireNode recorded = single(recordingReader.read(entry.wire));
          assertEquals(read.get("appFrameMsgOut") == null, recorded.get("appFrameMsgOut") == null,
              "message " + number);
          assertEquals(read.effort(), recorded.effort(), "message " + number);
        }
      } else {
        wire = browserWriter.write(List.of(WireNode.parse(fromBrowser, entry.protobuf)));
        WireNode read = serverReader.read(wire).get(0);
        if (read.get("timestamps") == null) { // these come back with the real time
          assertArrayEquals(entry.protobuf, read.toProtobuf(), "message " + number);
        }
        if (update == null) {
          assertArrayEquals(entry.wire, wire, "message " + number);
        }
      }
      written.add(new Entry(entry.toBrowser, entry.protobuf, wire));
    }

    if (update != null) {
      try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(Path.of(update)))) {
        out.writeInt(written.size());
        for (Entry entry : written) {
          out.writeByte(entry.toBrowser ? 0 : 1);
          out.writeInt(entry.protobuf.length);
          out.write(entry.protobuf);
          out.writeInt(entry.wire.length);
          out.write(entry.wire);
        }
      }
    }
  }
}
