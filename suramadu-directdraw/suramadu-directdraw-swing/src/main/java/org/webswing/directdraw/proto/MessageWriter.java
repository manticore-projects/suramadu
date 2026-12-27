package org.webswing.directdraw.proto;

import java.util.Arrays;

/**
 * Writes one message of {@code directdraw.proto} in the Protobuf binary format. Fields have to be
 * written in the order of their numbers. The method has to match the type in the definition, since
 * the format does not say how a number is encoded.
 */
public final class MessageWriter {

  static final int BYTES = 2;
  static final int FIXED32 = 5;

  private byte[] data;
  private int size;

  public MessageWriter() {
    this(32); // most messages are colors, rectangles and transforms
  }

  public MessageWriter(int expectedSize) {
    data = new byte[expectedSize];
  }

  public byte[] toByteArray() {
    return size == data.length ? data : Arrays.copyOf(data, size);
  }

  /** For {@code uint32}, {@code bool} and enums. */
  public MessageWriter uint32(int field, int value) {
    varint(field << 3); // wire type 0
    varint(value);
    return this;
  }

  public MessageWriter sint32(int field, int value) {
    return uint32(field, value << 1 ^ value >> 31);
  }

  public MessageWriter fixed32(int field, int value) {
    varint(field << 3 | FIXED32);
    ensure(4);
    for (int shift = 0; shift < 32; shift += 8) {
      data[size++] = (byte) (value >> shift);
    }
    return this;
  }

  public MessageWriter float32(int field, float value) {
    return fixed32(field, Float.floatToRawIntBits(value));
  }

  /** For {@code bytes}, {@code string} as UTF-8 and nested messages. */
  public MessageWriter bytes(int field, byte[] value) {
    varint(field << 3 | BYTES);
    varint(value.length);
    return raw(value, value.length);
  }

  /** Adds the fields of another writer. */
  public MessageWriter append(MessageWriter other) {
    return raw(other.data, other.size);
  }

  private MessageWriter raw(byte[] value, int length) {
    ensure(length);
    System.arraycopy(value, 0, data, size, length);
    size += length;
    return this;
  }

  private void varint(int value) {
    ensure(5);
    int rest = value;
    while ((rest & ~0x7f) != 0) {
      data[size++] = (byte) (rest | 0x80);
      rest >>>= 7;
    }
    data[size++] = (byte) rest;
  }

  private void ensure(int more) {
    if (more > data.length - size) {
      data = Arrays.copyOf(data, Math.max(data.length * 2, Math.addExact(size, more)));
    }
  }
}
