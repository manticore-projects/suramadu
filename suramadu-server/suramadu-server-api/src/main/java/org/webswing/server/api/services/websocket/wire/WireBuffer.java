package org.webswing.server.api.services.websocket.wire;

import java.util.Arrays;

/** Growing byte array without the locking of ByteArrayOutputStream. */
final class WireBuffer {

  private byte[] bytes = new byte[256];
  private int length;

  void write(int b) {
    if (length == bytes.length) {
      bytes = Arrays.copyOf(bytes, length * 2);
    }
    bytes[length++] = (byte) b;
  }

  void write(byte[] source) {
    if (length + source.length > bytes.length) {
      bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, length + source.length));
    }
    System.arraycopy(source, 0, bytes, length, source.length);
    length += source.length;
  }

  int length() {
    return length;
  }

  void clear() {
    length = 0;
  }

  /** Without zeros at the end, because the reader adds them again; at least one byte. */
  byte[] toTrimmedByteArray() {
    int n = length;
    while (n > 1 && length - n < WireCoder.MAX_MISSING && bytes[n - 1] == 0) {
      n--;
    }
    return Arrays.copyOf(bytes, n);
  }

  byte[] toByteArray() {
    return Arrays.copyOf(bytes, length);
  }
}
