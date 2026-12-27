package org.webswing.server.common.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Reads the Protobuf binary format: a sequence of tagged fields. Every access is checked against
 * the end of the message, because the bytes can come from a browser.
 */
public final class ProtoReader {

  /** Wire types: the lowest three bits of a tag. */
  static final int VARINT = 0;
  static final int FIXED64 = 1;
  static final int BYTES = 2;
  static final int FIXED32 = 5;

  private final byte[] data;
  private final int end;
  private int position;

  public ProtoReader(byte[] data) {
    this(data, 0, data.length);
  }

  private ProtoReader(byte[] data, int start, int end) {
    this.data = data;
    this.position = start;
    this.end = end;
  }

  public static int field(int tag) {
    return tag >>> 3;
  }

  static int wireType(int tag) {
    return tag & 7;
  }

  boolean hasMore() {
    return position < end;
  }

  /** The next tag, or 0 at the end of the message. */
  public int readTag() throws IOException {
    if (!hasMore()) {
      return 0;
    }
    int tag = (int) readVarint();
    if (field(tag) == 0) {
      throw new IOException("Invalid field number 0");
    }
    return tag;
  }

  long readVarint() throws IOException {
    long result = 0;
    for (int shift = 0; shift < 64; shift += 7) {
      if (position >= end) {
        throw truncated();
      }
      byte b = data[position++];
      result |= (long) (b & 0x7f) << shift;
      if (b >= 0) {
        return result;
      }
    }
    throw new IOException("Number is longer than 10 bytes");
  }

  int readFixed32() throws IOException {
    int from = advance(4);
    return data[from] & 0xff | (data[from + 1] & 0xff) << 8 | (data[from + 2] & 0xff) << 16
        | data[from + 3] << 24;
  }

  long readFixed64() throws IOException {
    return readFixed32() & 0xffffffffL | (long) readFixed32() << 32;
  }

  byte[] readBytes() throws IOException {
    int length = readLength();
    byte[] result = new byte[length];
    System.arraycopy(data, advance(length), result, 0, length);
    return result;
  }

  String readString() throws IOException {
    int length = readLength();
    return new String(data, advance(length), length, StandardCharsets.UTF_8);
  }

  /** A reader for the nested message at the current position, which is skipped here. */
  public ProtoReader readMessage() throws IOException {
    int length = readLength();
    int from = advance(length);
    return new ProtoReader(data, from, from + length);
  }

  /** Skips a nested message, a string or bytes and returns the length. */
  public int skipBytes() throws IOException {
    int length = readLength();
    advance(length);
    return length;
  }

  public void skipField(int tag) throws IOException {
    switch (wireType(tag)) {
      case VARINT -> readVarint();
      case FIXED64 -> advance(8);
      case BYTES -> skipBytes();
      case FIXED32 -> advance(4);
      default -> throw new IOException("Unknown wire type " + wireType(tag));
    }
  }

  private int readLength() throws IOException {
    long length = readVarint();
    if (length < 0 || length > end - position) {
      throw truncated();
    }
    return (int) length;
  }

  private int advance(int length) throws IOException {
    if (length > end - position) {
      throw truncated();
    }
    int from = position;
    position += length;
    return from;
  }

  private static IOException truncated() {
    return new IOException("Message ends in the middle of a field");
  }
}
