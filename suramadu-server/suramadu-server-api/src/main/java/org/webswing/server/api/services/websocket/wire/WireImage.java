package org.webswing.server.api.services.websocket.wire;

import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Pixels (ARGB) of a picture. Only plain 8 bit RGB and RGBA pictures are taken apart. */
final class WireImage {

  /** Larger pictures stay PNG: taking them apart would keep the connection busy for too long. */
  private static final int MAX_PIXELS = 1 << 21;
  private static final int MAX_BUSY_PIXELS = 80_000;
  private static final int IHDR = 0x49484452;
  private static final int IDAT = 0x49444154;
  private static final int IEND = 0x49454E44;

  int width;
  int height;
  int channels;
  int[] pixels;
  /** The PNG, packed better, if the pixels are not worth taking apart. */
  byte[] png;

  /** @return null when it isn't such a PNG; it is then sent as it is */
  static WireImage fromPng(byte[] png) {
    if (png.length < 57 || png[0] != (byte) 0x89 || png[1] != 'P' || png[24] != 8
        || png[25] != 2 && png[25] != 6 || png[28] != 0) {
      return null;
    }
    ByteBuffer in = ByteBuffer.wrap(png);
    WireImage image = new WireImage();
    image.width = in.getInt(16);
    image.height = in.getInt(20);
    image.channels = png[25] == 6 ? 4 : 3;
    if (image.width <= 0 || image.height <= 0
        || (long) image.width * image.height > MAX_PIXELS) {
      return null;
    }
    byte[] rows = new byte[(image.width * image.channels + 1) * image.height];
    Inflater inflater = new Inflater();
    try {
      int filled = 0;
      for (int p = 8; p + 12 <= png.length; p += 12 + in.getInt(p)) {
        int length = in.getInt(p);
        int type = in.getInt(p + 4);
        if (length < 0 || length > png.length - p - 12) {
          return null;
        }
        if (type == IDAT) {
          inflater.setInput(png, p + 8, length);
          int n;
          while (filled < rows.length
              && (n = inflater.inflate(rows, filled, rows.length - filled)) > 0) {
            filled += n;
          }
        } else if (type != IHDR && type != IEND) {
          return null; // palette, transparency, colour profile .. would get lost
        }
      }
      if (filled != rows.length || !image.unfilter(rows)) {
        return null;
      }
      if (image.isPhoto()) {
        image.png = image.repack(png);
      }
      return image;
    } catch (DataFormatException e) {
      return null;
    } finally {
      inflater.end();
    }
  }

  private static int predict(int filter, int a, int b, int c) {
    return switch (filter) {
      case 1 -> a;
      case 2 -> b;
      case 3 -> a + b >> 1;
      case 4 -> {
        int pa = Math.abs(b - c);
        int pb = Math.abs(a - c);
        int pc = Math.abs(a + b - 2 * c);
        yield pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
      }
      default -> 0;
    };
  }

  /** The application packs as fast as possible. Here is time to choose the best filter per row. */
  private byte[] repack(byte[] png) {
    int stride = width * channels;
    byte[] rows = new byte[(stride + 1) * height];
    int[] above = new int[stride];
    int[] row = new int[stride];
    byte[][] filtered = new byte[5][stride];
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int pixel = pixels[y * width + x];
        int i = x * channels;
        row[i] = pixel >> 16 & 255;
        row[i + 1] = pixel >> 8 & 255;
        row[i + 2] = pixel & 255;
        if (channels == 4) {
          row[i + 3] = pixel >>> 24;
        }
      }
      int best = 0;
      long bestSum = Long.MAX_VALUE;
      for (int filter : new int[] {1, 2, 4}) {
        long sum = 0;
        for (int x = 0; x < stride; x++) {
          int a = x >= channels ? row[x - channels] : 0;
          int c = x >= channels ? above[x - channels] : 0;
          byte difference = (byte) (row[x] - predict(filter, a, above[x], c));
          filtered[filter][x] = difference;
          sum += Math.abs(difference);
        }
        if (sum < bestSum) {
          bestSum = sum;
          best = filter;
        }
      }
      rows[y * (stride + 1)] = (byte) best;
      System.arraycopy(filtered[best], 0, rows, y * (stride + 1) + 1, stride);
      int[] swap = above;
      above = row;
      row = swap;
    }
    Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
    deflater.setInput(rows);
    deflater.finish();
    byte[] data = new byte[png.length];
    int n = deflater.deflate(data);
    boolean smaller = deflater.finished();
    deflater.end();
    if (!smaller) {
      return png;
    }
    ByteBuffer out = ByteBuffer.allocate(33 + n + 24);
    out.put(png, 0, 33); // signature and header
    chunk(out, IDAT, data, n);
    chunk(out, IEND, data, 0);
    return out.array();
  }

  private static void chunk(ByteBuffer out, int type, byte[] data, int length) {
    out.putInt(length);
    int start = out.position();
    out.putInt(type).put(data, 0, length);
    CRC32 crc = new CRC32();
    crc.update(out.array(), start, length + 4);
    out.putInt((int) crc.getValue());
  }

  /** Photos have few equal neighbours; reading a large one would block the browser noticeably. */
  private boolean isPhoto() {
    int busy = 0;
    for (int i = width; i < pixels.length; i++) {
      if (pixels[i] != pixels[i - 1] && pixels[i] != pixels[i - width]) {
        busy++;
      }
    }
    return busy > MAX_BUSY_PIXELS;
  }

  private boolean unfilter(byte[] rows) {
    int stride = width * channels;
    pixels = new int[width * height];
    byte[] above = new byte[stride];
    byte[] row = new byte[stride];
    for (int y = 0; y < height; y++) {
      int o = y * (stride + 1);
      int filter = rows[o++];
      if (filter < 0 || filter > 4) {
        return false;
      }
      for (int x = 0; x < stride; x++) {
        int a = x >= channels ? row[x - channels] & 255 : 0;
        int b = above[x] & 255;
        int c = x >= channels ? above[x - channels] & 255 : 0;
        row[x] = (byte) (rows[o + x] + predict(filter, a, b, c));
      }
      for (int x = 0; x < width; x++) {
        int i = x * channels;
        pixels[y * width + x] = (channels == 4 ? row[i + 3] & 255 : 255) << 24
            | (row[i] & 255) << 16 | (row[i + 1] & 255) << 8 | row[i + 2] & 255;
      }
      byte[] swap = above;
      above = row;
      row = swap;
    }
    return true;
  }
}
