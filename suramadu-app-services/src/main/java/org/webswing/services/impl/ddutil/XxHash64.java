package org.webswing.services.impl.ddutil;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/**
 * Streaming XXH64: a fast, non-cryptographic 64 bit hash, used to recognise images which the
 * browser has already received.
 *
 * @see <a href="https://github.com/Cyan4973/xxHash/blob/dev/doc/xxhash_spec.md">xxHash
 *      specification</a>
 */
final class XxHash64 {
  private static final VarHandle LONG =
      MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
  private static final VarHandle INT =
      MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);

  private static final long P1 = 0x9E3779B185EBCA87L;
  private static final long P2 = 0xC2B2AE3D27D4EB4FL;
  private static final long P3 = 0x165667B19E3779F9L;
  private static final long P4 = 0x85EBCA77C2B2AE63L;
  private static final long P5 = 0x27D4EB2F165667C5L;

  private static final int STRIPE = 32;

  private final long seed;
  private final byte[] buffer = new byte[STRIPE];
  private int buffered;
  private long total;
  private long v1;
  private long v2;
  private long v3;
  private long v4;

  XxHash64(long seed) {
    this.seed = seed;
    v1 = seed + P1 + P2;
    v2 = seed + P2;
    v3 = seed;
    v4 = seed - P1;
  }

  XxHash64 update(byte[] data, int offset, int length) {
    int pos = offset;
    int remaining = length;
    total += length;

    if (buffered > 0) {
      int n = Math.min(STRIPE - buffered, remaining);
      System.arraycopy(data, pos, buffer, buffered, n);
      buffered += n;
      pos += n;
      remaining -= n;
      if (buffered < STRIPE) {
        return this;
      }
      stripe(buffer, 0);
      buffered = 0;
    }
    while (remaining >= STRIPE) {
      stripe(data, pos);
      pos += STRIPE;
      remaining -= STRIPE;
    }
    System.arraycopy(data, pos, buffer, 0, remaining);
    buffered = remaining;
    return this;
  }

  long getValue() {
    long h;
    if (total >= STRIPE) {
      h = Long.rotateLeft(v1, 1) + Long.rotateLeft(v2, 7) + Long.rotateLeft(v3, 12)
          + Long.rotateLeft(v4, 18);
      h = merge(h, v1);
      h = merge(h, v2);
      h = merge(h, v3);
      h = merge(h, v4);
    } else {
      h = seed + P5;
    }
    h += total;

    int pos = 0;
    for (; pos + 8 <= buffered; pos += 8) {
      h = Long.rotateLeft(h ^ round(0, (long) LONG.get(buffer, pos)), 27) * P1 + P4;
    }
    if (pos + 4 <= buffered) {
      h = Long.rotateLeft(h ^ ((int) INT.get(buffer, pos) & 0xFFFFFFFFL) * P1, 23) * P2 + P3;
      pos += 4;
    }
    for (; pos < buffered; pos++) {
      h = Long.rotateLeft(h ^ (buffer[pos] & 0xFF) * P5, 11) * P1;
    }

    h = (h ^ h >>> 33) * P2;
    h = (h ^ h >>> 29) * P3;
    return h ^ h >>> 32;
  }

  private void stripe(byte[] data, int pos) {
    v1 = round(v1, (long) LONG.get(data, pos));
    v2 = round(v2, (long) LONG.get(data, pos + 8));
    v3 = round(v3, (long) LONG.get(data, pos + 16));
    v4 = round(v4, (long) LONG.get(data, pos + 24));
  }

  private static long round(long acc, long input) {
    return Long.rotateLeft(acc + input * P2, 31) * P1;
  }

  private static long merge(long h, long v) {
    return (h ^ round(0, v)) * P1 + P4;
  }
}
