package org.webswing.server.api.services.websocket.wire;

import org.webswing.server.api.services.websocket.wire.WireSchema.Field;
import org.webswing.server.api.services.websocket.wire.WireSchema.Message;
import org.webswing.server.api.services.websocket.wire.WireSchema.Role;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One message as a tree, readable from and writable to Protobuf. A value is an {@code Integer}
 * (floats as their bits), {@code String}, {@code byte[]}, {@code WireNode}, {@code WireImage}, or a
 * list of these for a repeated field; null means that the field is absent.
 */
final class WireNode {

  /** Our own messages nest far less; this only stops a manipulated message. */
  static final int MAX_DEPTH = 64;

  final Message message;
  final Object[] values;

  WireNode(Message message) {
    this.message = message;
    this.values = new Object[message.fields.length];
  }

  Object get(String name) {
    return values[index(name)];
  }

  void set(String name, Object value) {
    values[index(name)] = value;
  }

  private int index(String name) {
    for (int i = 0; i < values.length; i++) {
      if (message.fields[i].name.equals(name)) {
        return i;
      }
    }
    throw new IllegalArgumentException(message.name + "." + name);
  }

  @SuppressWarnings("unchecked")
  static List<Object> list(Object value) {
    return value == null ? List.of() : (List<Object>) value;
  }

  /**
   * How many bytes there are to predict. Fonts and the like are only copied, and pictures take
   * longer than their size as PNG suggests.
   */
  long effort() {
    long result = 2;
    for (int i = 0; i < values.length; i++) {
      Field field = message.fields[i];
      if (field.repeated) {
        for (Object value : list(values[i])) {
          result += effort(field, value);
        }
      } else if (values[i] != null) {
        result += effort(field, values[i]);
      }
    }
    return result;
  }

  private static long effort(Field field, Object value) {
    if (value instanceof WireNode node) {
      return node.effort();
    }
    if (value instanceof byte[] bytes) {
      return field.role == Role.PICTURE ? 4L * bytes.length : 4;
    }
    return value instanceof String text ? text.length() + 2 : 4;
  }

  // ─── Protobuf ───────────────────────────────────────────────────────

  static WireNode parse(Message message, byte[] bytes) throws IOException {
    try {
      return new Reader(bytes).message(message, bytes.length, 0);
    } catch (IndexOutOfBoundsException e) {
      throw new IOException("Truncated " + message.name, e);
    }
  }

  private static final class Reader {
    private final byte[] bytes;
    private int position;

    Reader(byte[] bytes) {
      this.bytes = bytes;
    }

    private int varint() {
      int result = 0;
      for (int shift = 0;; shift += 7) {
        byte b = bytes[position++];
        if (shift < 32) {
          result |= (b & 127) << shift;
        }
        if (b >= 0) {
          return result;
        }
      }
    }

    private WireNode message(Message message, int end, int depth) throws IOException {
      if (depth > MAX_DEPTH) {
        throw new IOException("Message is nested too deeply");
      }
      WireNode node = new WireNode(message);
      while (position < end) {
        int tag = varint();
        int index = message.indexOf(tag >>> 3);
        if (index < 0) {
          throw new IOException("Unknown field " + (tag >>> 3) + " in " + message.name);
        }
        Field field = message.fields[index];
        Object value;
        switch (tag & 7) {
          case 0 -> {
            int v = varint();
            value = field.type == 'i' ? v >>> 1 ^ -(v & 1) : v;
          }
          case 2 -> {
            int length = varint();
            int stop = position + length;
            if (length < 0 || stop > end) {
              throw new IOException("Truncated " + message.name + "." + field.name);
            }
            value = switch (field.type) {
              case ':' -> message(field.message, stop, depth + 1);
              case 's' -> new String(bytes, position, length, StandardCharsets.UTF_8);
              case 'b' -> Arrays.copyOfRange(bytes, position, stop);
              default -> throw new IOException("Packed field " + field.name);
            };
            position = stop;
          }
          case 5 -> {
            value = bytes[position] & 255 | (bytes[position + 1] & 255) << 8
                | (bytes[position + 2] & 255) << 16 | bytes[position + 3] << 24;
            position += 4;
          }
          default -> throw new IOException("Unsupported type of " + field.name);
        }
        if (field.repeated) {
          if (node.values[index] == null) {
            node.values[index] = new ArrayList<>();
          }
          list(node.values[index]).add(value);
        } else {
          node.values[index] = value;
        }
      }
      return node;
    }
  }

  byte[] toProtobuf() {
    WireBuffer out = new WireBuffer();
    write(out);
    return out.toByteArray();
  }

  private void write(WireBuffer out) {
    for (int i = 0; i < values.length; i++) {
      if (values[i] == null) {
        continue;
      }
      if (message.fields[i].repeated) {
        for (Object value : list(values[i])) {
          write(message.fields[i], value, out);
        }
      } else {
        write(message.fields[i], values[i], out);
      }
    }
  }

  private static void write(Field field, Object value, WireBuffer out) {
    switch (field.type) {
      case ':', 's', 'b' -> {
        byte[] bytes = value instanceof WireNode n ? n.toProtobuf()
            : value instanceof String s ? s.getBytes(StandardCharsets.UTF_8) : (byte[]) value;
        varint(field.number << 3 | 2, out);
        varint(bytes.length, out);
        out.write(bytes);
      }
      case 'f', 'x' -> {
        varint(field.number << 3 | 5, out);
        int v = (Integer) value;
        out.write(v);
        out.write(v >> 8);
        out.write(v >> 16);
        out.write(v >> 24);
      }
      default -> {
        varint(field.number << 3, out);
        int v = (Integer) value;
        if (field.type == 'i') {
          varint(v << 1 ^ v >> 31, out);
        } else {
          varint(v, out);
        }
      }
    }
  }

  private static void varint(int value, WireBuffer out) {
    int v = value;
    while ((v & ~127) != 0) {
      out.write(v & 127 | 128);
      v >>>= 7;
    }
    out.write(v);
  }
}
