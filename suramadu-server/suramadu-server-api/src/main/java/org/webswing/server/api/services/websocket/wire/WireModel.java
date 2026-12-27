package org.webswing.server.api.services.websocket.wire;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Guesses values, texts and pixels from what the connection has seen before. A value is compared
 * with several guesses, most likely first; only when all of them are wrong its difference to the
 * last value is written.
 *
 * <p>
 * Twin of {@code wire-model.ts}. All tables have a fixed size, so the memory of a connection does
 * not grow, and what drops out of them does so on both sides at the same time.
 */
class WireModel extends WireCoder {

  /** What a value is, which decides how to guess and how to write it. */
  static final int NUMBER = 0;
  static final int FLOAT = 1;
  static final int SYMBOL = 2;
  static final int REFERENCE = 3;
  static final int COLOR = 4;

  private static final int SELECTORS = 320;
  private static final int MIN_MATCH = 4;
  private static final int MAX_GUESSES = 16;
  private static final int BUCKET = 4;
  private static final int KEPT_TEXTS = 16;
  private static final int TEXT_WITH_ZERO = KEPT_TEXTS + 1;
  private static final int MAX_TEXT_MATCH = 24;
  private static final int LONG_TEXT = KEPT_TEXTS + 2;
  private static final int MAX_TEXT = 4096;
  private static final byte[] NO_TEXT = new byte[0];

  // Values seen, and where a similar sequence occurred before
  private final int[] history;
  private final int[] historyField;
  private final int historyMask;
  private int historyEnd = 1;
  private final int[] longSequence;
  private final int[] shortSequence;
  private int match;
  private int matchLength;
  private int misses;
  private int longHash;
  private int previous1;
  private int previous2;
  private int previous3;
  private int previous4;

  // What followed in the same field
  private final int[] last;
  private final int[] beforeLast;
  private final int[] fieldHits;
  private final int[] followers;
  private final int[] longFollowers;
  private final int tableMask;
  private final int[] buckets;
  private final int bucketMask;

  private final int[] guesses = new int[MAX_GUESSES];
  private final int[] guessKind = new int[MAX_GUESSES];
  private int guessCount;

  /** Column of the drawing position: what is painted below each other is often alike. */
  int column;
  /** A guess the caller has for the next value. */
  private int extraGuess;
  private boolean hasExtraGuess;
  /** Values in this message; the limit stops a manipulated one. */
  int valueCount;
  private final int maxValues;
  /** Over everything since the connection was opened. */
  private int checksum;

  WireModel(boolean writing, int slotBits, int tableBits, int fields, int maxValues) {
    super(writing, slotBits, SELECTORS, fields);
    this.maxValues = maxValues;
    history = new int[1 << tableBits];
    historyField = new int[1 << tableBits];
    historyMask = history.length - 1;
    longSequence = new int[1 << tableBits];
    shortSequence = new int[1 << tableBits];
    followers = new int[1 << tableBits];
    longFollowers = new int[1 << tableBits];
    tableMask = historyMask;
    buckets = new int[BUCKET << tableBits - 3];
    bucketMask = (1 << tableBits - 3) - 1;
    last = new int[fields];
    beforeLast = new int[fields];
    fieldHits = new int[fields];
    recentTexts = new Object[fields];
  }

  // ─── Values ─────────────────────────────────────────────────────────

  final void guessNext(int value) {
    extraGuess = value;
    hasExtraGuess = true;
  }

  private void guess(int value, int kind) {
    for (int i = 0; i < guessCount; i++) {
      if (guesses[i] == value) {
        return;
      }
    }
    guesses[guessCount] = value;
    guessKind[guessCount++] = kind;
  }

  final int value(int field, int value, int kind) throws IOException {
    return value(field, value, kind, 0);
  }

  /**
   * Writes or reads one value.
   *
   * @param field where it belongs to, less than the number of fields given to the constructor
   * @param value when writing; ignored when reading
   * @param context anything else that tells something about it
   */
  final int value(int field, int value, int kind, int context) throws IOException {
    if (++valueCount > maxValues) {
      throw new IOException("Message is too long");
    }
    weightField = field;
    int l1 = last[field];
    int l2 = beforeLast[field];

    // the same sequence of values earlier in this connection
    int longIndex = hash(longHash, field) >>> 7 & tableMask;
    int shortIndex =
        hash(hash(previous1, previous2, previous3), previous4, field) >>> 7 & tableMask;
    if (matchLength < MIN_MATCH) {
      int p = longSequence[longIndex];
      if (p > 0 && historyField[p] == field && p != match) {
        match = p;
        matchLength = MIN_MATCH;
        misses = 0;
      }
    }
    int near = shortSequence[shortIndex];
    boolean matching = match > 0 && historyField[match] == field && match != historyEnd;
    int followerIndex = hash(field, l1, 1) >>> 5 & tableMask;
    int longFollowerIndex = hash(hash(field, l1, l2), previous1) >>> 5 & tableMask;
    int sequenceIndex = hash(hash(field, previous1, previous2), 7) >>> 5 & tableMask;
    int place = kind == REFERENCE || kind == FLOAT ? column : previous2;
    int bucket = (hash(field, place, 3) >>> 6 & bucketMask) * BUCKET;

    guessCount = 0;
    if (matching) {
      guess(history[match], 0);
    }
    if (near > 0 && historyField[near] == field) {
      guess(history[near], 7);
    }
    guess(longFollowers[longFollowerIndex], 1);
    guess(followers[sequenceIndex], 2);
    guess(followers[followerIndex], 3);
    guess(l1, 4);
    if (kind == NUMBER) {
      guess(l1 + (l1 - l2), 5);
    } else if (kind == FLOAT) {
      float next = Float.intBitsToFloat(l1) * 2 - Float.intBitsToFloat(l2);
      if (!Float.isNaN(next)) {
        guess(Float.floatToRawIntBits(next), 5);
      }
    }
    if (hasExtraGuess) {
      hasExtraGuess = false;
      guess(extraGuess, 6);
    }
    int fromBucket = kind == REFERENCE ? BUCKET : kind == FLOAT ? 1 : 2;
    for (int i = 0; i < fromBucket; i++) {
      if (buckets[bucket + i] != 0) {
        guess(buckets[bucket + i], 8 + i);
      }
    }

    int length = matching ? Math.min(matchLength, 15) : 0;
    int fieldHistory = fieldHits[field];
    int result = value;
    boolean hit = false;
    for (int i = 0; i < guessCount && !hit; i++) {
      int k = guessKind[i];
      int g = guesses[i];
      context(hash(hash(field, context), k, length + 1000));
      context(hash(hash(field, fieldHistory & 255), k, i + 300));
      context(hash(hash(field, g), k, i + 500));
      context(hash(hash(field, g), previous1, i + 800));
      context(hash(field, guessCount, i + 900));
      context(hash(bucket, k, i + 600));
      if (bit(g == value ? 1 : 0, 64 + k * 16 + length) == 1) {
        hit = true;
        result = g;
        fieldHits[field] = fieldHistory << 3 | (i == 0 ? 1 : i == 1 ? 2 : 3);
      }
    }
    if (!hit) {
      result = surprise(field, value, kind, l1, context, fieldHistory);
      fieldHits[field] = fieldHistory << 3;
    }

    // remember it
    if (matching) {
      if (history[match] == result) {
        matchLength++;
        misses = 0;
      } else {
        matchLength = 0;
        if (++misses > 16) {
          match = 0;
        }
      }
    }
    if (match > 0) {
      match = match + 1 & historyMask;
    }
    int j = 0;
    while (j < BUCKET - 1 && buckets[bucket + j] != result) {
      j++;
    }
    for (; j > 0; j--) {
      buckets[bucket + j] = buckets[bucket + j - 1];
    }
    buckets[bucket] = result;
    history[historyEnd] = result;
    historyField[historyEnd] = field;
    shortSequence[shortIndex] = historyEnd;
    longSequence[longIndex] = historyEnd;
    longHash = (longHash + hash(result, field, 1)) * (0x2F0B4C47 << 4);
    historyEnd = historyEnd + 1 & historyMask;
    if (historyEnd == 0) {
      historyEnd = 1;
    }
    followers[followerIndex] = result;
    longFollowers[longFollowerIndex] = result;
    followers[sequenceIndex] = result;
    beforeLast[field] = l1;
    last[field] = result;
    previous4 = previous3;
    previous3 = previous2;
    previous2 = previous1;
    previous1 = hash(result, field);
    checksum = hash(checksum, result);
    return result;
  }

  /** No guess was right. */
  private int surprise(int field, int value, int kind, int before, int context, int fieldHistory)
      throws IOException {
    return switch (kind) {
      case FLOAT -> surprisingFloat(field, value, before, context, fieldHistory);
      case COLOR -> surprisingColor(field, value, before);
      case SYMBOL -> number(field, value, context);
      default -> before + number(field, value - before, context);
    };
  }

  /** A signed number: how many bits it has, then the bits; the upper ones can be guessed. */
  final int number(int field, int value, int context) throws IOException {
    int zigzag = value << 1 ^ value >> 31;
    int bits = 32 - Integer.numberOfLeadingZeros(zigzag);
    int k = 1;
    for (int i = 5; i >= 0; i--) {
      context(hash(field, k, 5000));
      context(hash(hash(field, context), k, 6000));
      context(hash(k, 7000));
      k = k << 1 | bit(bits >> i & 1, 1 + i);
    }
    bits = k & 63;
    if (bits > 32) {
      throw new IOException("Damaged message");
    }
    if (bits <= 1) {
      return bits == 0 ? 0 : -1;
    }
    int result = 1;
    for (int i = bits - 2; i >= 0; i--) {
      int b = zigzag >>> i & 1;
      int depth = bits - 2 - i;
      if (depth < 4 || i == 0) {
        context(hash(hash(field, bits), i, depth < 4 ? result : 77));
        context(hash(bits, i * 64 + 8000, depth < 3 ? result : 78));
        b = bit(b, 10 + Math.min(depth, 5) + (i == 0 ? 8 : 0));
      } else {
        b = plainBit(b);
      }
      result = result << 1 | b;
    }
    return result >>> 1 ^ -(result & 1);
  }

  private int surprisingFloat(int field, int value, int before, int context, int fieldHistory)
      throws IOException {
    float a = Float.intBitsToFloat(value);
    int form =
        !writing ? 0 : isFraction(a, 1) ? 0 : isFraction(a, 64) ? 1 : isFraction(a, 1000) ? 3 : 2;
    context(hash(field, 9001));
    context(hash(field, fieldHistory & 63, 9002));
    if (bit(form == 0 ? 1 : 0, 30) == 1) {
      form = 0;
    } else {
      context(hash(field, 9003));
      context(9004);
      if (bit(form == 1 ? 1 : 0, 31) == 1) {
        form = 1;
      } else {
        context(hash(field, 9005));
        context(9006);
        form = bit(form == 3 ? 1 : 0, 31) == 1 ? 3 : 2;
      }
    }
    if (form == 2) {
      int result = 1;
      for (int i = 31; i >= 0; i--) {
        int b = value >>> i & 1;
        if (i >= 15) {
          context(hash(field, result, 9100));
          context(hash(result, 9101));
          b = bit(b, 32);
        } else {
          b = plainBit(b);
        }
        result = result << 1 | b;
      }
      return result;
    }
    int scale = form == 0 ? 1 : form == 1 ? 64 : 1000;
    double near = Math.max(-1e6, Math.min(1e6, Float.intBitsToFloat(before)));
    int base = (int) Math.floor(near * scale + 0.5);
    int scaled = base + number(form == 0 ? field : field + 5000 + form,
        writing ? (int) (a * scale) - base : 0, context);
    return Float.floatToRawIntBits((float) ((double) scaled / scale));
  }

  private static boolean isFraction(float a, int scale) {
    float scaled = a * scale;
    return scaled == Math.rint(scaled) && Math.abs(scaled) < 4e6 && Float
        .floatToRawIntBits((float) ((double) (int) scaled / scale)) == Float.floatToRawIntBits(a);
  }

  /** Red first; the others change similarly. */
  private int surprisingColor(int field, int value, int before) throws IOException {
    int result = 0;
    int change = 0;
    for (int i = 0; i < 4; i++) {
      int shift = i == 0 ? 16 : i == 1 ? 24 : i == 2 ? 8 : 0;
      int old = before >>> shift & 255;
      int base = i == 0 || i == 3 ? old : old + change;
      int difference = (byte) ((value >>> shift & 255) - base);
      context(hash(i, Math.max(-9, Math.min(9, change)), 9300));
      context(hash(field, i, 9301));
      if (bit(difference != 0 ? 1 : 0, 33) == 1) {
        int bits = difference & 255;
        int r = 1;
        for (int b = 7; b >= 0; b--) {
          context(hash(r, i, 9400));
          context(hash(r, 9401));
          r = r << 1 | bit(bits >> b & 1, 34);
        }
        difference = (byte) r;
      } else {
        difference = 0;
      }
      int channel = base + difference & 255;
      if (i < 3) {
        change = (byte) (channel - old);
      }
      result |= channel << shift;
    }
    return result;
  }

  // ─── Text ───────────────────────────────────────────────────────────

  private static final int TEXT_SIZE = 1 << 16;
  private static final int TEXT_TABLE = 1 << 14;
  private static final int COLUMNS = 1 << 12;

  private final byte[] text = new byte[TEXT_SIZE];
  private int textEnd = 8;
  private final int[] textTable = new int[TEXT_TABLE];
  private int textMatch;
  private int textMatchLength;
  private final Object[] recentTexts;
  private final byte[][] columnTexts = new byte[COLUMNS][];

  final String text(int field, String value) throws IOException {
    @SuppressWarnings("unchecked")
    List<String> recent = (List<String>) recentTexts[field];
    if (recent == null) {
      recentTexts[field] = recent = new ArrayList<>();
    }
    byte[] bytes = NO_TEXT;
    int form = 0;
    if (writing) {
      form = recent.indexOf(value) + 1;
      if (form == 0) {
        bytes = value.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
          if (b == 0) {
            form = TEXT_WITH_ZERO;
          }
        }
        if (bytes.length > MAX_TEXT) {
          form = LONG_TEXT;
        }
      }
    }
    form = value(field, form, SYMBOL);
    if (form > 0 && form <= recent.size()) {
      String result = recent.remove(form - 1);
      recent.add(0, result);
      return result;
    }
    if (form == LONG_TEXT) {
      return new String(attachment(ATTACHED_TEXT, bytes), StandardCharsets.UTF_8);
    }
    if (form != 0 && form != TEXT_WITH_ZERO) {
      throw new IOException("Damaged message");
    }
    int length = form == 0 ? -1 : number(field, bytes.length, 1);
    if (length > MAX_TEXT) {
      throw new IOException("Damaged message");
    }
    int c = (hash(column, field) >>> 6) & COLUMNS - 1;
    byte[] above = columnTexts[c] == null ? NO_TEXT : columnTexts[c];
    WireBuffer read = new WireBuffer();
    weightField = field;
    text[textEnd++ & TEXT_SIZE - 1] = 0;
    textMatchLength = 0;
    for (int i = 0; length < 0 || i < length; i++) {
      int b = character(field, i < bytes.length ? bytes[i] & 255 : 0, i, above);
      if (b == 0 && length < 0) {
        break;
      }
      if (i > MAX_TEXT) {
        throw new IOException("Text is too long");
      }
      read.write(b);
    }
    columnTexts[c] = read.toByteArray();
    String result = writing ? value : new String(columnTexts[c], StandardCharsets.UTF_8);
    recent.add(0, result);
    if (recent.size() > KEPT_TEXTS) {
      recent.remove(KEPT_TEXTS);
    }
    return result;
  }

  // ─── Attachments ────────────────────────────────────────────────────

  private static final int ATTACHED_TEXT = 3104;
  private static final int DICTIONARY_SIZE = 32768;
  private static final int MAX_ATTACHMENT = 1 << 26;

  /** Behind the message, the first one last. */
  private final List<byte[]> attachments = new ArrayList<>();
  private byte[] received;
  private byte[] dictionary = NO_TEXT;
  private int attachedBytes;

  /** How much of the last message was only copied. */
  final int attachedBytes() {
    return attachedBytes;
  }

  private int receivedEnd;

  final byte[] finish() {
    attachedBytes = 0;
    if (attachments.isEmpty()) {
      return finishWriting(false).toTrimmedByteArray();
    }
    WireBuffer out = finishWriting(true);
    for (int i = attachments.size() - 1; i >= 0; i--) {
      out.write(attachments.get(i));
      attachedBytes += attachments.get(i).length;
    }
    attachments.clear();
    return out.toByteArray();
  }

  final void start(byte[] message) throws IOException {
    valueCount = 0;
    if (writing) {
      startWriting();
    } else {
      received = message;
      receivedEnd = message.length;
      startReading(message);
    }
  }

  /**
   * Four bits of the checksum at the end of a message. If the two sides have ever got out of step,
   * this or one of the next messages reveals it, instead of being read as plausible nonsense.
   */
  final void check() throws IOException {
    for (int i = 28; i < 32; i++) {
      int expected = checksum >>> i & 1;
      if (plainBit(expected) != expected) {
        throw new IOException("Damaged message");
      }
    }
  }

  /** Large data that isn't worth guessing: fonts, long texts, pictures in other formats. */
  final byte[] attachment(int field, byte[] value) throws IOException {
    return attachment(field, value, NO_TEXT);
  }

  /** The end of the attachment before serves as dictionary, as such messages are similar. */
  final byte[] plainAttachment(int field, byte[] value) throws IOException {
    byte[] result = attachment(field, value, dictionary);
    dictionary = result.length <= DICTIONARY_SIZE ? result
        : Arrays.copyOfRange(result, result.length - DICTIONARY_SIZE, result.length);
    return result;
  }

  private byte[] attachment(int field, byte[] value, byte[] known) throws IOException {
    byte[] packed = value;
    int size = value.length;
    if (writing && size > 200) {
      packed = deflate(value, known);
    }
    boolean deflated = value(field + 1, packed != value ? 1 : 0, SYMBOL) == 1;
    size = value(field + 2, size, NUMBER);
    int length = deflated ? value(field + 3, packed.length, NUMBER) : size;
    if (writing) {
      attachments.add(packed);
      return value;
    }
    if (length < 0 || length > receivedEnd || size < 0 || size > MAX_ATTACHMENT) {
      throw new IOException("Damaged message");
    }
    receivedEnd -= length;
    byte[] result = Arrays.copyOfRange(received, receivedEnd, receivedEnd + length);
    return deflated ? inflate(result, size, known) : result;
  }

  /** @return the same array when it doesn't get noticeably smaller */
  private static byte[] deflate(byte[] value, byte[] known) {
    Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
    try {
      deflater.setDictionary(known);
      deflater.setInput(value);
      deflater.finish();
      byte[] result = new byte[value.length - value.length / 20];
      int n = deflater.deflate(result);
      return deflater.finished() ? Arrays.copyOf(result, n) : value;
    } finally {
      deflater.end();
    }
  }

  private static byte[] inflate(byte[] value, int size, byte[] known) throws IOException {
    Inflater inflater = new Inflater(true);
    try {
      inflater.setDictionary(known);
      inflater.setInput(value);
      byte[] result = new byte[size];
      int n = 0;
      int read;
      while (n < size && (read = inflater.inflate(result, n, size - n)) > 0) {
        n += read;
      }
      if (n != size) {
        throw new IOException("Damaged message");
      }
      return result;
    } catch (DataFormatException e) {
      throw new IOException("Damaged message", e);
    } finally {
      inflater.end();
    }
  }

  private int textAt(int position) {
    return text[position & TEXT_SIZE - 1] & 255;
  }

  private int character(int field, int value, int index, byte[] above) throws IOException {
    int c1 = textAt(textEnd - 1);
    int c2 = textAt(textEnd - 2);
    int c3 = textAt(textEnd - 3);
    int c4 = textAt(textEnd - 4);
    int c5 = textAt(textEnd - 5);
    int order3 = hash(c1, c2, c3);
    int entry = hash(order3, c4, c5) >>> 4 & TEXT_TABLE - 1;
    if (textMatchLength == 0) {
      textMatch = textTable[entry];
      if (textMatch > 0) {
        while (textMatchLength < MAX_TEXT_MATCH
            && textAt(textMatch - 1 - textMatchLength) == textAt(textEnd - 1 - textMatchLength)) {
          textMatchLength++;
        }
      }
    }
    int expected = textMatchLength > 0 ? textAt(textMatch) : -1;
    int above1 = index < above.length ? above[index] & 255 : 0;
    int above2 = index + 1 < above.length ? above[index + 1] & 255 : 0;
    int shape = kindOf(c1) * 64 + kindOf(c2) * 16 + kindOf(c3) * 4 + kindOf(c4);
    int r = 1;
    for (int i = 7; i >= 0; i--) {
      context(hash(hash(r, 1, field), column));
      context(hash(hash(r, 2), c1));
      context(hash(hash(r, 3), c1, c2));
      context(hash(hash(r, 4), order3));
      context(hash(hash(r, 5), order3, hash(c4, field)));
      context(hash(hash(r, 6, column), shape, Math.min(index, 3)));
      context(hash(hash(r, 7, above1), above2, kindOf(c1)));
      context(hash(hash(r, 8, above1), c1, c2));
      int e = expected >= 0 && (expected | 256) >> i + 1 == r ? (expected >> i & 1) * 2 + 1 : 0;
      context(hash(e * 32 + textMatchLength, 9, e == 0 ? r : 0));
      r = r << 1 | bit(value >> i & 1, 40 + (e == 0 ? 0 : 1 + textMatchLength / 5));
    }
    int result = r & 255;
    checksum = hash(checksum, result);
    textTable[entry] = textEnd;
    text[textEnd++ & TEXT_SIZE - 1] = (byte) result;
    if (textMatchLength > 0) {
      if (expected == result) {
        textMatchLength = Math.min(textMatchLength + 1, MAX_TEXT_MATCH);
        textMatch++;
      } else {
        textMatchLength = 0;
      }
    }
    return result;
  }

  private static int kindOf(int c) {
    return c >= '0' && c <= '9' ? 1
        : c == ',' || c == '.' || c == '-' || c == ' ' ? 2 : c == 0 ? 0 : 3;
  }

  // ─── Pictures ───────────────────────────────────────────────────────

  private static final int COLOR_TABLE = 1 << 16;
  private static final int MAX_KEPT_PIXELS = 1 << 20;
  private static final int LONG_RUN = 16;

  /** Colour that followed the same neighbours. */
  private int[] colorTable;
  /** Latest first. An animation repeats most pixels of the picture before. */
  private final List<WireImage> recentImages = new ArrayList<>();

  // the neighbours of the current pixel
  private int west;
  private int north;
  private int northWest;
  private int northEast;
  private int earlier;
  private int colorIndex;

  private int expectedPixel(int[] pixels, int[] old, int width, int i) {
    int x = i % width;
    north = i >= width ? pixels[i - width] : x > 0 ? pixels[i - 1] : 0;
    west = x > 0 ? pixels[i - 1] : north;
    northWest = i >= width && x > 0 ? pixels[i - width - 1] : north;
    northEast = i >= width && x < width - 1 ? pixels[i - width + 1] : north;
    earlier = old != null ? old[i] : north;
    colorIndex = hash(hash(west, north, northEast), northWest, earlier) >>> 6 & COLOR_TABLE - 1;
    int color = colorTable[colorIndex];
    return color != 0 ? color : old != null ? earlier : west;
  }

  final WireImage image(int field, WireImage value) throws IOException {
    WireImage image = writing ? value : new WireImage();
    image.width = value(field, image.width, NUMBER);
    image.height = value(field + 1, image.height, NUMBER);
    image.channels = value(field + 2, image.channels, SYMBOL);
    int width = image.width;
    long size = (long) width * image.height;
    if (width <= 0 || image.height <= 0 || size > 1 << 22) {
      throw new IOException("Damaged message");
    }
    int n = (int) size;
    if (!writing) {
      image.pixels = new int[n];
    }
    if (colorTable == null) {
      colorTable = new int[COLOR_TABLE];
    }
    int[] pixels = image.pixels;
    int[] old = null;
    for (int i = 0; i < recentImages.size() && old == null; i++) {
      WireImage r = recentImages.get(i);
      if (r.width == width && r.height == image.height) {
        old = r.pixels;
        recentImages.remove(i);
      }
    }
    weightField = field;
    int hitHistory = 0;
    int run = 0;
    boolean afterRun = false;
    for (int i = 0; i < n; i++) {
      if (run >= LONG_RUN) {
        int length = 0;
        if (writing) {
          while (i + length < n
              && pixels[i + length] == expectedPixel(pixels, old, width, i + length)) {
            length++;
          }
        }
        length = runLength(length);
        if (length > n - i) {
          throw new IOException("Damaged message");
        }
        for (int stop = i + length; i < stop; i++) {
          pixels[i] = expectedPixel(pixels, old, width, i);
        }
        run = 0;
        hitHistory = 0xFFFF;
        if (i == n) {
          break;
        }
        afterRun = true;
      }
      int expected = expectedPixel(pixels, old, width, i);
      int same = (west == north ? 1 : 0) | (north == northWest ? 2 : 0)
          | (north == northEast ? 4 : 0) | (west == northWest ? 8 : 0) | (earlier == north ? 16 : 0)
          | (earlier == west ? 32 : 0);
      guessCount = 0;
      guess(expected, 0);
      guess(west, 1);
      guess(north, 2);
      guess(earlier, 3);
      guess(northEast, 4);
      guess(northWest, 5);
      int pixel = pixels[i];
      boolean hit = false;
      for (int j = afterRun ? 1 : 0; j < guessCount && !hit; j++) {
        int k = guessKind[j];
        int g = guesses[j];
        context(hash(same, k, 9500));
        context(hash(hitHistory & 255, k, 9501));
        context(hash(g, k, 9502));
        context(j == 0 ? hash(colorIndex, 9503) : hash(g, west, 9504 + k));
        if (bit(pixel == g ? 1 : 0, 36 + Math.min(j, 3)) == 1) {
          hit = true;
          pixel = g;
          run = j == 0 ? run + 1 : 0;
          hitHistory = hitHistory << 2 | (j == 0 ? 3 : 1);
        }
      }
      if (!hit) {
        pixel = surprisingPixel(pixel);
        run = 0;
        hitHistory <<= 2;
      }
      afterRun = false;
      checksum = hash(checksum, pixel);
      pixels[i] = pixel;
      colorTable[colorIndex] = pixel;
    }
    recentImages.add(0, image);
    int kept = 0;
    for (int i = 0; i < recentImages.size(); i++) {
      kept += recentImages.get(i).pixels.length;
      if (kept > MAX_KEPT_PIXELS || i >= 32) {
        recentImages.subList(i, recentImages.size()).clear();
      }
    }
    return image;
  }

  private int runLength(int value) throws IOException {
    int v = value + 1;
    int bits = 32 - Integer.numberOfLeadingZeros(v);
    int n = 1;
    while (true) {
      context(hash(n - 1, 9600));
      if (bit(n < bits ? 1 : 0, 25) == 0) {
        break;
      }
      if (++n > 24) {
        throw new IOException("Damaged message");
      }
    }
    int r = 1;
    for (int i = n - 2; i >= 0; i--) {
      context(hash(hash(n, i), n - 2 - i < 3 ? r : 0, 9601));
      r = r << 1 | bit(v >> i & 1, 26);
    }
    return r - 1;
  }

  /** Difference to what the neighbours suggest: alpha, green, red, blue. */
  private int surprisingPixel(int value) throws IOException {
    int result = 0;
    int greenChange = 0;
    int magnitude = 0;
    for (int s = 0; s < 4; s++) {
      int shift = s == 0 ? 24 : s == 1 ? 8 : s == 2 ? 16 : 0;
      int a = west >>> shift & 255;
      int b = north >>> shift & 255;
      int c = northWest >>> shift & 255;
      int g = Math.max(Math.min(a, b), Math.min(Math.max(a, b), a + b - c));
      if (s >= 2) {
        g = Math.max(0, Math.min(255, g + greenChange));
      }
      int busy = Math.min(15, Math.abs(a - c) + Math.abs(b - c) >> 2);
      int difference = (byte) ((value >>> shift & 255) - g);
      int zigzag = (difference << 1 ^ difference >> 31) & 255;
      int r = 1;
      for (int i = 7; i >= 0; i--) {
        context(hash(r, s, 9700));
        context(hash(hash(r, s), busy, 9701));
        context(hash(hash(r, s), Math.min(magnitude, 20), 9702));
        context(hash(hash(r, s, g >> 2), busy, 9706));
        r = r << 1 | bit(zigzag >> i & 1, 20 + s);
      }
      zigzag = r & 255;
      difference = zigzag >>> 1 ^ -(zigzag & 1);
      int channel = g + difference & 255;
      if (s == 1) {
        greenChange = channel - g;
      }
      magnitude = s == 0 ? 0 : magnitude + zigzag;
      result |= channel << shift;
    }
    return result;
  }
}
