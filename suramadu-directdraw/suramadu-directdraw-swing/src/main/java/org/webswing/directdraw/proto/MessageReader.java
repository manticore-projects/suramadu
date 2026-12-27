package org.webswing.directdraw.proto;

import java.util.Arrays;

/** Reads the messages of {@link MessageWriter} back, for painting on the server. */
public final class MessageReader {

  private final byte[] data;
  private int position;
  private int tag;

  public MessageReader(byte[] data) {
    this.data = data;
  }

  /** Moves to the next field, whose value has to be read before the next call. */
  public boolean next() {
    if (position == data.length) {
      return false;
    }
    tag = varint();
    return true;
  }

  public int field() {
    return tag >>> 3;
  }

  public int varint() {
    int result = 0;
    int shift = 0;
    byte b;
    do {
      b = data[position++];
      result |= (b & 0x7f) << shift;
      shift += 7;
    } while (b < 0);
    return result;
  }

  public float float32() {
    int bits = 0;
    for (int shift = 0; shift < 32; shift += 8) {
      bits |= (data[position++] & 0xff) << shift;
    }
    return Float.intBitsToFloat(bits);
  }

  public byte[] bytes() {
    int length = varint();
    position += length;
    return Arrays.copyOfRange(data, position - length, position);
  }

  /** The values of the fields 1, 2 .. of a message that starts with floats, or their defaults. */
  public static float[] floats(byte[] message, float... defaults) {
    MessageReader in = new MessageReader(message);
    while (in.next() && in.field() <= defaults.length) {
      defaults[in.field() - 1] = in.float32();
    }
    return defaults;
  }
}
