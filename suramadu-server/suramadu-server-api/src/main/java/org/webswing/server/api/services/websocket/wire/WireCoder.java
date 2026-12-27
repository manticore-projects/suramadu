package org.webswing.server.api.services.websocket.wire;

import java.io.IOException;
import java.util.Arrays;

/**
 * Turns yes/no decisions into bytes and back. Each decision comes with a set of contexts; how often
 * it was "yes" in these contexts gives its probability, and the range coder spends about
 * {@code -log2(probability)} bits on it. A decision that was guessed right costs next to nothing.
 *
 * <p>
 * Writing and reading run through the same method and therefore learn the same. This class has a
 * twin in the browser ({@code wire-coder.ts}): <b>every calculation has to give the same result in
 * Java and JavaScript</b>. That is why there are only 32 bit integers and the basic operations of
 * double, which IEEE 754 defines exactly, and no {@code Math.exp} or {@code Math.log}.
 */
class WireCoder {

  /** The writer may leave out so many zeros at the end. Reading further means damaged data. */
  static final int MAX_MISSING = 32;

  private static final int MAX_CONTEXTS = 10;
  private static final int COUNT_LIMIT = 127;
  private static final double LEARNING_RATE = 0.02;
  private static final double START_WEIGHT = 0.27;

  private static final double[] STRETCH = new double[4096];
  private static final double[] SQUASH = new double[4097];
  private static final int[] RATE = new int[128];

  static {
    for (int i = 0; i < 4096; i++) {
      double p = (i + 0.5) / 4096;
      STRETCH[i] = ln(p / (1 - p));
    }
    for (int i = 0; i <= 4096; i++) {
      SQUASH[i] = 1 / (1 + exp(-(i - 2048) / 170.0));
    }
    for (int i = 0; i < RATE.length; i++) {
      RATE[i] = (int) (65536 / (i + 1.6));
    }
  }

  final boolean writing;

  // Range coder
  private long low;
  private int range;
  private int pending;
  private int carried;
  private final WireBuffer out = new WireBuffer();
  private byte[] in;
  private int position;
  private int code;

  // Prediction. A slot has the probability in the upper 22 bits, below how often it was used
  private final int[] slots;
  private final int slotMask;
  private final double[] weights;
  private final double[] fieldWeights;
  private final int[] contexts = new int[MAX_CONTEXTS];
  private final double[] inputs = new double[MAX_CONTEXTS];
  private int count;

  /** Selects the second set of weights. */
  int weightField;

  WireCoder(boolean writing, int slotBits, int selectors, int fields) {
    this.writing = writing;
    slots = new int[1 << slotBits];
    slotMask = slots.length - 1;
    Arrays.fill(slots, 1 << 31);
    weights = new double[selectors * MAX_CONTEXTS];
    fieldWeights = new double[fields * MAX_CONTEXTS];
    Arrays.fill(weights, START_WEIGHT);
    Arrays.fill(fieldWeights, START_WEIGHT);
  }

  private static double ln(double value) {
    double v = value;
    int e = 0;
    while (v >= 2) {
      v /= 2;
      e++;
    }
    while (v < 1) {
      v *= 2;
      e--;
    }
    double y = (v - 1) / (v + 1);
    double square = y * y;
    double sum = 0;
    double term = y;
    for (int i = 1; i < 60; i += 2) {
      sum += term / i;
      term *= square;
    }
    return 2 * sum + e * 0.6931471805599453;
  }

  private static double exp(double value) {
    double v = value / 1024;
    double sum = 1;
    double term = 1;
    for (int i = 1; i < 20; i++) {
      term *= v / i;
      sum += term;
    }
    for (int i = 0; i < 10; i++) {
      sum *= sum;
    }
    return sum;
  }

  static int hash(int a, int b) {
    return (a * 0x2C1B3C6D + b) * 0x297A2D39 ^ a >>> 13;
  }

  static int hash(int a, int b, int c) {
    return hash(hash(a, b), c);
  }

  // ─── Range coder ────────────────────────────────────────────────────

  void startWriting() {
    out.clear();
    low = 0;
    range = -1;
    pending = 0;
    carried = -1;
  }

  void startReading(byte[] bytes) throws IOException {
    in = bytes;
    position = 0;
    range = -1;
    code = 0;
    for (int i = 0; i < 4; i++) {
      code = code << 8 | next();
    }
  }

  private int next() throws IOException {
    if (position < in.length) {
      return in[position++] & 255;
    }
    if (position++ > in.length + MAX_MISSING + 4) {
      throw new IOException("Damaged message");
    }
    return 0;
  }

  private void shift() {
    if (low < 0xFF000000L || low > 0xFFFFFFFFL) {
      int carry = (int) (low >>> 32);
      if (carried >= 0) {
        out.write(carried + carry);
      }
      for (; pending > 0; pending--) {
        out.write(255 + carry);
      }
      carried = (int) (low >>> 24) & 255;
    } else {
      pending++;
    }
    low = (low & 0xFFFFFFL) << 8;
  }

  /**
   * @param complete write all bytes, because something else follows; otherwise only as many as are
   *        needed to tell this message from any other
   */
  WireBuffer finishWriting(boolean complete) {
    if (!complete) {
      long high = low + (range & 0xFFFFFFFFL) - 1;
      for (int bits = 32; bits >= 0; bits--) {
        long mask = (1L << bits) - 1;
        long candidate = (low + mask) & ~mask;
        if (candidate <= high) {
          low = candidate;
          break;
        }
      }
    }
    for (int i = 0; i < 5; i++) {
      shift();
    }
    return out;
  }

  /** @param probability of a 1, from 1 to 65535 */
  private int code(int bit, int probability) throws IOException {
    int bound = (range >>> 16) * probability;
    int result = bit;
    if (writing) {
      if (bit != 0) {
        range = bound;
      } else {
        low += bound & 0xFFFFFFFFL;
        range -= bound;
      }
      while ((range & 0xFF000000) == 0) {
        range <<= 8;
        shift();
      }
    } else {
      if (Integer.compareUnsigned(code, bound) < 0) {
        range = bound;
        result = 1;
      } else {
        code -= bound;
        range -= bound;
        result = 0;
      }
      while ((range & 0xFF000000) == 0) {
        range <<= 8;
        code = code << 8 | next();
      }
    }
    return result;
  }

  /** A decision nobody can guess, such as the last digits of a number. */
  final int plainBit(int bit) throws IOException {
    return code(bit, 32768);
  }

  // ─── Prediction ─────────────────────────────────────────────────────

  final void context(int hash) {
    int h = hash * 0x9E3779B1;
    contexts[count++] = (h ^ h >>> 15) & slotMask;
  }

  private static double squash(double x) {
    double q = x * 170 + 2048;
    if (q < 0.001) {
      q = 0.001;
    }
    if (q > 4095.99) {
      q = 4095.99;
    }
    int i = (int) q;
    return SQUASH[i] + (SQUASH[i + 1] - SQUASH[i]) * (q - i);
  }

  /**
   * One decision in the contexts given before.
   *
   * @param bit when writing; ignored when reading
   * @param selector first set of weights
   * @return the decision
   */
  final int bit(int bit, int selector) throws IOException {
    int w = selector * MAX_CONTEXTS;
    int u = weightField * MAX_CONTEXTS;
    double sumW = 0;
    double sumU = 0;
    for (int i = 0; i < count; i++) {
      double x = STRETCH[slots[contexts[i]] >>> 20];
      inputs[i] = x;
      sumW += x * weights[w + i];
      sumU += x * fieldWeights[u + i];
    }
    double p1 = squash((sumW + sumU) * 0.5);
    int probability = (int) (p1 * 65536);
    int result = code(bit, Math.max(1, Math.min(65535, probability)));

    double error = (result - p1) * LEARNING_RATE;
    int target = result == 1 ? (1 << 22) - 1 : 0;
    for (int i = 0; i < count; i++) {
      weights[w + i] += error * inputs[i];
      fieldWeights[u + i] += error * inputs[i];
      int slot = slots[contexts[i]];
      int used = slot & 1023;
      int p = slot >>> 10;
      p += (int) ((long) (target - p) * RATE[used] >> 16);
      slots[contexts[i]] = p << 10 | (used < COUNT_LIMIT ? used + 1 : used);
    }
    count = 0;
    return result;
  }
}
