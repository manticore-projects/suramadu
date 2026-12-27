package org.webswing.directdraw.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FontDataTest {

  @TempDir
  Path dir;

  private static byte[] woff2() {
    return Arrays.copyOf("wOF2".getBytes(StandardCharsets.US_ASCII), 100);
  }

  @Test
  void prefersTheWoff2FileNextToTheFont() throws IOException {
    Path ttf = Files.write(dir.resolve("My.Font-Bold.ttf"), new byte[] {1, 2, 3});
    assertNull(FontData.knownHash(ttf.toString()));
    assertArrayEquals(new byte[] {1, 2, 3}, FontData.load(ttf.toString()).bytes());

    Files.write(dir.resolve("My.Font-Bold.woff2"), woff2());
    FontData data = FontData.load(ttf.toString());
    assertArrayEquals(woff2(), data.bytes());
    assertEquals(64, data.hash().length());
    assertEquals(data.hash(), FontData.knownHash(ttf.toString()));
  }

  @Test
  void ignoresAnInvalidWoff2File() throws IOException {
    Path ttf = Files.write(dir.resolve("a.ttf"), new byte[] {1, 2, 3});
    Files.write(dir.resolve("a.woff2"), "<html>not found</html>".repeat(9).getBytes());
    assertArrayEquals(new byte[] {1, 2, 3}, FontData.load(ttf.toString()).bytes());
  }

  @Test
  void missingFontIsAnError() {
    assertThrows(IOException.class, () -> FontData.load(dir.resolve("none.ttf").toString()));
    assertThrows(IOException.class, () -> FontData.load(WebFontRegistry.KEY_PREFIX + "none"));
  }
}
