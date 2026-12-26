package org.webswing.services.impl.ddutil;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

class XxHash64Test {

  @Test
  void knownValues() {
    assertEquals(0xEF46DB3751D8E999L, hash("", 0));
    assertEquals(0xD24EC4F1A98C6E5BL, hash("a", 0));
    assertEquals(0x44BC2CF5AD770999L, hash("abc", 0));
  }

  @Test
  void partsGiveTheSameResult() {
    byte[] data = "0123456789".repeat(20).getBytes(StandardCharsets.US_ASCII);
    long expected = new XxHash64(5).update(data, 0, data.length).getValue();
    for (int size = 1; size < 70; size++) {
      XxHash64 hash = new XxHash64(5);
      for (int pos = 0; pos < data.length; pos += size) {
        hash.update(data, pos, Math.min(size, data.length - pos));
      }
      assertEquals(expected, hash.getValue());
    }
  }

  private static long hash(String text, long seed) {
    byte[] data = text.getBytes(StandardCharsets.US_ASCII);
    return new XxHash64(seed).update(data, 0, data.length).getValue();
  }
}
