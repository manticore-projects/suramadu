package org.webswing.server.common.util;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Writes the Protobuf binary format. Fields have to be written in the order of their numbers. */
public final class ProtoWriter {

  private byte[] data = new byte[256];
  private int size;

  public byte[] toByteArray() {
    return Arrays.copyOf(data, size);
  }

  void writeTag(int field, int wireType) {
    writeVarint(field << 3 | wireType);
  }

  void writeVarint(long value) {
    ensure(10);
    long rest = value;
    while ((rest & ~0x7fL) != 0) {
      data[size++] = (byte) (rest | 0x80);
      rest >>>= 7;
    }
    data[size++] = (byte) rest;
  }

  void writeFixed32(int value) {
    ensure(4);
    for (int shift = 0; shift < 32; shift += 8) {
      data[size++] = (byte) (value >> shift);
    }
  }

  void writeFixed64(long value) {
    writeFixed32((int) value);
    writeFixed32((int) (value >> 32));
  }

  public void writeBytes(int field, byte[] value) {
    writeTag(field, ProtoReader.BYTES);
    writeVarint(value.length);
    ensure(value.length);
    System.arraycopy(value, 0, data, size, value.length);
    size += value.length;
  }

  public void writeString(int field, String value) {
    writeBytes(field, value.getBytes(StandardCharsets.UTF_8));
  }

  /** Starts a nested message. The result has to be passed to {@link #endMessage}. */
  public int beginMessage(int field) {
    writeTag(field, ProtoReader.BYTES);
    ensure(1);
    return ++size; // one byte for the length, which is enough for most messages
  }

  public void endMessage(int start) {
    int length = size - start;
    int more = (31 - Integer.numberOfLeadingZeros(length | 1)) / 7;
    if (more > 0) {
      ensure(more);
      System.arraycopy(data, start, data, start + more, length);
    }
    size = start - 1;
    writeVarint(length);
    size += length;
  }

  private void ensure(int more) {
    if (more > data.length - size) {
      data = Arrays.copyOf(data, Math.max(data.length * 2, Math.addExact(size, more)));
    }
  }
}
