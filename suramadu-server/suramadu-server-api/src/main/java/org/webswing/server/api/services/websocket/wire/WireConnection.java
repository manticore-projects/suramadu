package org.webswing.server.api.services.websocket.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Suramadu's own format between server and browser, much smaller than Protobuf with deflate. Inside
 * the server and towards the application, messages stay Protobuf.
 *
 * <p>
 * The format learns from everything sent before. One object belongs to one WebSocket connection, so
 * a reconnect and every mirror view start afresh and can never be out of step. After an exception
 * the connection can't be used any more.
 */
public final class WireConnection {

  private static final WireSchema.Message TO_BROWSER =
      WireSchema.message("ServerToBrowserFrameMsgOutProto");

  private final WireCodec writer;
  private final WireCodec reader;
  private final WireBudget budget;

  public WireConnection() {
    this(() -> System.nanoTime() / 1_000_000);
  }

  WireConnection(LongSupplier clock) {
    budget = new WireBudget(clock);
    WireTimestamps timestamps = new WireTimestamps();
    writer = WireCodec.toBrowser(true, timestamps);
    reader = WireCodec.fromBrowser(false, timestamps);
  }

  /** The results have to be sent in the order of the calls. */
  public byte[] write(byte[] protobuf) throws IOException {
    try {
      WireNode message = WireNode.parse(TO_BROWSER, protobuf);
      long effort = message.effort();
      boolean plain = !budget.isAffordable(effort);
      byte[] result = writer.write(List.of(message), plain);
      if (plain) {
        budget.plain(effort);
      } else {
        budget.predicted(effort, result.length - writer.attachedBytes());
      }
      return result;
    } catch (RuntimeException e) {
      throw new IOException("Message can't be written", e);
    }
  }

  /** @return one or more Protobuf messages */
  public List<byte[]> read(byte[] bytes) throws IOException {
    try {
      List<byte[]> result = new ArrayList<>();
      for (WireNode node : reader.read(bytes)) {
        result.add(node.toProtobuf());
      }
      return result;
    } catch (RuntimeException e) {
      throw new IOException("Message can't be read", e);
    }
  }
}
