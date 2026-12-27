package org.webswing.server.api.services.websocket.wire;

import org.webswing.server.api.services.websocket.wire.WireSchema.Field;
import org.webswing.server.api.services.websocket.wire.WireSchema.Message;
import org.webswing.server.api.services.websocket.wire.WireSchema.Role;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Walks through a message and hands every value to {@link WireModel}, together with what is known
 * at this point. One instance serves one direction of one connection and gets better with every
 * message; both ends must see the same messages in the same order.
 *
 * <p>
 * Twin of {@code wire-codec.ts}. Differences to Protobuf, apart from the size:
 * <ul>
 * <li>A drawing constant is written where it is used first, not in a list before.
 * <li>The numbers of graphics contexts only mean something within one picture and are given anew.
 * <li>Pictures are sent as pixels.
 * <li>Timestamps stay on the server, see {@link WireTimestamps}.
 * <li>A message can be Protobuf, only deflated, when predicting it would take too long. The memory
 * for predictions stays as it is then.
 * </ul>
 */
final class WireCodec extends WireModel {

  // Ranges of field numbers for WireModel; the first belong to the schema
  private static final int MASKS = 1000;
  private static final int COUNTS = 1100;
  private static final int SECOND_COORDINATE = 2100;
  private static final int ATTACHMENTS = 3100;
  private static final int IMAGES = 3110;
  private static final int MORE = 3120;
  private static final int FRAME = 3121;
  private static final int CONSTANT_ID = 3122;
  private static final int CONSTANT_TYPE = 3123;
  private static final int OPERATION = 3124;
  private static final int PLAIN = 3125;
  private static final int PLAIN_FRAME = 3126;
  private static final int UNUSED_CONSTANTS = 3130;
  private static final int PLAIN_DATA = 3131;
  private static final int WIDTH = 3140;
  private static final int HEIGHT = 3150;
  private static final int FONTS = 3160;
  private static final int ARGUMENT_COUNT = 3170;
  private static final int HAS_IMAGE = 3190;
  private static final int ARGUMENTS = 3210;
  private static final int FIELDS = 3340;

  private static final int END = 99;
  private static final int MAX_OPERATION = 15;
  private static final int NEW_CONSTANT = 0x40000000;
  private static final int COPY_AREA = 5;
  private static final int GRAPHICS_DISPOSE = 6;
  private static final int GRAPHICS_SWITCH = 7;
  private static final int GRAPHICS_CREATE = 8;
  private static final int TRANSFORM_OF_CREATE = ARGUMENTS + GRAPHICS_CREATE * 8 + 1;

  private static final Message IMAGE = WireSchema.message("WebImageProto");
  private static final Message INSTRUCTION = WireSchema.message("DrawInstructionProto");
  private static final Message CONSTANT = WireSchema.message("DrawConstantProto");
  private static final Message FONT = WireSchema.message("FontFaceProto");
  private static final Message TO_BROWSER =
      WireSchema.message("ServerToBrowserFrameMsgOutProto");
  private static final Message TIMESTAMPS = WireSchema.message("TimestampsMsgInProto");
  private static final int TRANSFORM = CONSTANT.indexOf(4);

  private final Message root;
  private final WireTimestamps timestamps;
  /** Frames written or read, or the last one the browser has reported. */
  private int frame;

  private int depth;
  private int newestConstant;
  private int operation;
  private int operationBefore;

  // The picture being drawn
  private List<Object> constants = new ArrayList<>();
  private int constantsDone;
  private List<Integer> graphics = new ArrayList<>();
  private int graphicsCount;

  // Where transforms move the origin to
  private static final int POSITIONS = 1 << 16;
  private static final int LOOKUP = 1 << 14;
  private static final int MOVES = 1 << 12;
  private final int[] positionId = new int[POSITIONS];
  private final float[] positionX = new float[POSITIONS];
  private final float[] positionY = new float[POSITIONS];
  private final int[] idAtPosition = new int[LOOKUP];
  private final float[] nextMoveX = new float[MOVES];
  private final float[] nextMoveY = new float[MOVES];
  private final boolean[] hasNextMove = new boolean[MOVES];
  private int lastMove;
  private float x;
  private float y;
  private float expectedX = Float.NaN;
  private float expectedY = Float.NaN;

  private WireCodec(boolean writing, String root, WireTimestamps timestamps, int slotBits,
      int tableBits, int maxValues) {
    super(writing, slotBits, tableBits, FIELDS, maxValues);
    this.root = WireSchema.message(root);
    this.timestamps = timestamps;
  }

  /** Everything the browser receives. */
  static WireCodec toBrowser(boolean writing, WireTimestamps timestamps) {
    return new WireCodec(writing, "ServerToBrowserFrameMsgOutProto", timestamps, 18, 15, 1 << 23);
  }

  /** Everything the browser sends. These are far fewer and simpler values. */
  static WireCodec fromBrowser(boolean writing, WireTimestamps timestamps) {
    return new WireCodec(writing, "BrowserToServerFrameMsgInProto", timestamps, 16, 12, 1 << 18);
  }

  byte[] write(List<WireNode> messages) throws IOException {
    return write(messages, false);
  }

  /** @param plain write Protobuf instead of predicting the values */
  byte[] write(List<WireNode> messages, boolean plain) throws IOException {
    start(null);
    for (int i = 0; i < messages.size(); i++) {
      if (value(PLAIN, plain ? 1 : 0, SYMBOL) == 1) {
        plain(messages.get(i));
      } else {
        node(root, messages.get(i), 0);
      }
      value(MORE, i + 1 < messages.size() ? 1 : 0, SYMBOL);
    }
    check();
    return finish();
  }

  List<WireNode> read(byte[] bytes) throws IOException {
    start(bytes);
    List<WireNode> result = new ArrayList<>();
    do {
      result.add(value(PLAIN, 0, SYMBOL) == 1 ? plain(null) : node(root, null, 0));
    } while (value(MORE, 0, SYMBOL) == 1);
    check();
    return result;
  }

  private WireNode plain(WireNode message) throws IOException {
    boolean timed = false;
    if (writing && message.message == TO_BROWSER
        && message.get("appFrameMsgOut") instanceof WireNode content
        && content.get("sendTimestamp") != null) {
      timestamps.sent(content.get("startTimestamp"), content.get("sendTimestamp"));
      frame++;
      content.set("startTimestamp", "#");
      content.set("sendTimestamp", "#" + frame);
      timed = true;
    }
    if (value(PLAIN_FRAME, timed ? 1 : 0, SYMBOL) == 1 && !writing) {
      frame++;
    }
    byte[] bytes = plainAttachment(PLAIN_DATA, writing ? message.toProtobuf() : new byte[0]);
    return writing ? message : WireNode.parse(root, bytes);
  }

  // ─── Messages ───────────────────────────────────────────────────────

  private WireNode node(Message message, WireNode source, int parent) throws IOException {
    if (message == IMAGE) {
      return image(source);
    }
    if (++depth > WireNode.MAX_DEPTH) {
      throw new IOException("Message is nested too deeply");
    }
    WireNode node = writing ? source : new WireNode(message);
    Object[] values = node.values;
    int mask = 0;
    for (int i = 0; i < values.length; i++) {
      if (values[i] != null) {
        mask |= 1 << i;
      }
    }
    mask = value(MASKS + message.id, mask, SYMBOL, parent);
    if (mask >>> values.length != 0) {
      throw new IOException("Damaged message");
    }
    for (int i = 0; i < values.length; i++) {
      if ((mask >> i & 1) == 0) {
        continue;
      }
      Field field = message.fields[i];
      if (field.role == Role.SEND_TIMESTAMP) {
        timestamps(message, node, i);
      } else if (field.role == Role.START_TIMESTAMP) {
        continue; // together with the other one
      } else if (field.repeated) {
        values[i] = repeated(field, values[i]);
      } else {
        values[i] = field(field, values[i], 0);
      }
    }
    depth--;
    return node;
  }

  private void timestamps(Message message, WireNode node, int send) throws IOException {
    if (message != TIMESTAMPS) { // a frame on its way to the browser
      if (writing) {
        frame++;
        timestamps.sent(node.get("startTimestamp"), node.values[send]);
      } else {
        frame++;
        node.set("startTimestamp", "#");
        node.values[send] = "#" + frame;
      }
      return;
    }
    int number = writing ? Integer.parseInt(((String) node.values[send]).substring(1)) : 0;
    frame += value(FRAME, number - frame, SYMBOL);
    if (!writing) {
      node.set("startTimestamp", timestamps.start(frame));
      node.values[send] = timestamps.send(frame);
    }
  }

  private List<Object> repeated(Field field, Object source) throws IOException {
    List<Object> list = WireNode.list(source);
    int count = value(COUNTS + field.id, list.size(), NUMBER);
    if (count < 0) {
      throw new IOException("Damaged message");
    }
    List<Object> result = new ArrayList<>(Math.min(count, 1024));
    for (int i = 0; i < count; i++) {
      Object value = writing ? list.get(i) : null;
      if (field.role == Role.POINTS) {
        result.add(value((i & 1) == 0 ? field.id : SECOND_COORDINATE + field.id, asInt(value),
            field.type == 'f' ? FLOAT : NUMBER, Math.min(i, 20)));
      } else {
        result.add(field(field, value, Math.min(i, 3)));
      }
    }
    return result;
  }

  private static int asInt(Object value) {
    return value == null ? 0 : (Integer) value;
  }

  private Object field(Field field, Object value, int context) throws IOException {
    switch (field.type) {
      case ':':
        return node(field.message, (WireNode) value, field.id);
      case 's':
        return text(field.id, (String) value);
      case 'b':
        return bytes(field, value);
      case 'f':
        if (!Float.isNaN(expectedX)) {
          if (field.role == Role.X) {
            guessNext(Float.floatToRawIntBits(expectedX));
          } else if (field.role == Role.Y) {
            guessNext(Float.floatToRawIntBits(expectedY));
          }
        }
        return value(field.id, asInt(value), FLOAT, context);
      case 'x':
        return value(field.id, asInt(value), COLOR, context);
      case 't':
      case 'e':
        return value(field.id, asInt(value), SYMBOL, context);
      default:
        return value(field.id, asInt(value), NUMBER, context);
    }
  }

  private Object bytes(Field field, Object value) throws IOException {
    byte[] bytes = writing ? (byte[]) value : new byte[0];
    WireImage image =
        writing && field.role == Role.PICTURE ? WireImage.fromPng(bytes) : null;
    if (image != null && image.png != null) {
      bytes = image.png;
      image = null;
    }
    int form = value(field.id, bytes.length == 0 ? 0 : image != null ? 2 : 1, SYMBOL);
    return switch (form) {
      case 0 -> bytes;
      case 1 -> attachment(ATTACHMENTS, bytes);
      case 2 -> image(IMAGES, image);
      default -> throw new IOException("Damaged message");
    };
  }

  // ─── Drawing ────────────────────────────────────────────────────────

  private WireNode image(WireNode source) throws IOException {
    if (++depth > WireNode.MAX_DEPTH) {
      throw new IOException("Message is nested too deeply");
    }
    int level = Math.min(depth, 9);
    WireNode node = writing ? source : new WireNode(IMAGE);
    List<Object> outerConstants = constants;
    int outerDone = constantsDone;
    List<Integer> outerGraphics = graphics;
    int outerCount = graphicsCount;
    constants = writing ? WireNode.list(node.values[3]) : new ArrayList<>();
    constantsDone = 0;
    graphics = new ArrayList<>();
    graphicsCount = 0;

    node.values[0] = value(WIDTH + level, asInt(node.values[0]), NUMBER);
    node.values[1] = value(HEIGHT + level, asInt(node.values[1]), NUMBER);
    List<Object> fonts = WireNode.list(node.values[4]);
    int fontCount = value(FONTS, fonts.size(), SYMBOL);
    if (fontCount > 0) {
      List<Object> read = new ArrayList<>();
      for (int i = 0; i < fontCount; i++) {
        read.add(node(FONT, writing ? (WireNode) fonts.get(i) : null, 1));
      }
      node.values[4] = read;
    }

    List<Object> instructions = WireNode.list(node.values[2]);
    List<Object> read = new ArrayList<>();
    operation = 0;
    operationBefore = 0;
    while (true) {
      WireNode next = read.size() < instructions.size() ? (WireNode) instructions.get(read.size())
          : null;
      next = instruction(next);
      if (next == null) {
        break;
      }
      read.add(next);
    }
    if (!read.isEmpty()) {
      node.values[2] = read;
    }
    define(value(UNUSED_CONSTANTS, constants.size() - constantsDone, SYMBOL), 0);
    if (!writing && !constants.isEmpty()) {
      node.values[3] = constants;
    }
    constants = outerConstants;
    constantsDone = outerDone;
    graphics = outerGraphics;
    graphicsCount = outerCount;
    depth--;
    return node;
  }

  /** @return null at the end of the picture */
  private WireNode instruction(WireNode source) throws IOException {
    int op = value(OPERATION, source == null ? END : asInt(source.values[0]), SYMBOL,
        operation * 16 + operationBefore);
    if (op == END) {
      return null;
    }
    if (op < 0 || op >= MAX_OPERATION) {
      throw new IOException("Unknown drawing operation " + op);
    }
    operationBefore = operation;
    operation = op;
    WireNode node = writing ? source : new WireNode(INSTRUCTION);
    node.values[0] = op;
    List<Object> arguments = WireNode.list(node.values[1]);
    int count = value(ARGUMENT_COUNT + op, arguments.size(), SYMBOL);
    if (count > 0) {
      List<Object> read = new ArrayList<>(Math.min(count, 1024));
      for (int i = 0; i < count; i++) {
        int argument = writing ? asInt(arguments.get(i)) : 0;
        int field = ARGUMENTS + op * 8 + Math.min(i, 7);
        if (i == 0 && op >= GRAPHICS_DISPOSE && op <= GRAPHICS_CREATE) {
          read.add(graphics(op, field, argument));
        } else if (op == COPY_AREA) {
          read.add(value(field, argument, NUMBER));
        } else {
          read.add(reference(field, argument));
        }
      }
      if (!writing) {
        node.values[1] = read;
      }
    }
    if (value(HAS_IMAGE + op, node.values[2] != null ? 1 : 0, SYMBOL) == 1) {
      int before = operationBefore;
      node.values[2] = image((WireNode) node.values[2]);
      operation = op;
      operationBefore = before;
    }
    return node;
  }

  /** The number of a graphics context: its place among the open ones, the last used first. */
  private int graphics(int op, int field, int id) throws IOException {
    if (op == GRAPHICS_CREATE) {
      int number = writing ? id : ++graphicsCount;
      graphics.add(0, number);
      return number;
    }
    int place = value(field, graphics.indexOf(id), SYMBOL);
    if (place < 0 || place >= graphics.size()) {
      return 0; // never created: the browser ignores it, as it does with Protobuf
    }
    Integer number = graphics.remove(place);
    if (op == GRAPHICS_SWITCH) {
      graphics.add(0, number);
    }
    return number;
  }

  /** A drawing constant, which is defined here when it is used for the first time. */
  private int reference(int field, int id) throws IOException {
    int token = id;
    if (writing && id != 0) {
      for (int i = constantsDone; i < constants.size(); i++) {
        if (asInt(((WireNode) constants.get(i)).values[0]) == id) {
          token = NEW_CONSTANT + i - constantsDone;
          break;
        }
      }
    }
    expectedX = Float.NaN;
    if (field == TRANSFORM_OF_CREATE && hasNextMove[lastMove]) {
      expectedX = x + nextMoveX[lastMove];
      expectedY = y + nextMoveY[lastMove];
      int known = idAtPosition[positionHash(expectedX, expectedY, LOOKUP)];
      int p = known & POSITIONS - 1;
      guessNext(known != 0 && positionId[p] == known && isSame(positionX[p], expectedX)
          && isSame(positionY[p], expectedY) ? known : NEW_CONSTANT);
    }
    int result = value(field, token, REFERENCE);
    if (result >= NEW_CONSTANT) {
      define(result - NEW_CONSTANT + 1, field);
      result = asInt(((WireNode) constants.get(constantsDone - 1)).values[0]);
    }
    if (field == TRANSFORM_OF_CREATE) {
      moveTo(result);
    }
    return result;
  }

  /** By their bits, as in the browser: 0.0 and -0.0 are different, NaN is equal to itself. */
  private static boolean isSame(float a, float b) {
    return Float.floatToIntBits(a) == Float.floatToIntBits(b);
  }

  private static int positionHash(float x, float y, int size) {
    return hash(Float.floatToIntBits(x), Float.floatToIntBits(y)) >>> 5 & size - 1;
  }

  private void moveTo(int transform) {
    int p = transform & POSITIONS - 1;
    if (transform == 0 || positionId[p] != transform) {
      column = 0;
      return;
    }
    float moveX = positionX[p] - x;
    float moveY = positionY[p] - y;
    nextMoveX[lastMove] = moveX;
    nextMoveY[lastMove] = moveY;
    hasNextMove[lastMove] = true;
    lastMove = positionHash(moveX, moveY, MOVES);
    x = positionX[p];
    y = positionY[p];
    column = (int) Math.max(-1e6f, Math.min(1e6f, x)) * 31 + 7;
  }

  private void define(int count, int usedBy) throws IOException {
    if (count < 0 || writing && count > constants.size() - constantsDone) {
      throw new IOException("Damaged message");
    }
    for (int i = count; i > 0; i--) {
      WireNode constant = constant(writing ? (WireNode) constants.get(constantsDone) : null,
          i == 1 ? usedBy : 0);
      if (!writing) {
        constants.add(constant);
      }
      constantsDone++;
    }
  }

  private WireNode constant(WireNode source, int usedBy) throws IOException {
    WireNode node = writing ? source : new WireNode(CONSTANT);
    Object[] values = node.values;
    int id = newestConstant + 1
        + value(CONSTANT_ID, asInt(values[0]) - newestConstant - 1, NUMBER);
    values[0] = id;
    newestConstant = id;
    int type = 0;
    for (int i = 1; i < values.length; i++) {
      if (values[i] != null) {
        type = i;
      }
    }
    type = value(CONSTANT_TYPE, type, SYMBOL, usedBy);
    if (type < 0 || type >= values.length) {
      throw new IOException("Damaged message");
    }
    if (type > 0) {
      values[type] = field(CONSTANT.fields[type], values[type], 0);
    }
    rememberPosition(id, type == TRANSFORM ? (WireNode) values[type] : null);
    return node;
  }

  private void rememberPosition(int id, WireNode transform) {
    int p = id & POSITIONS - 1;
    positionId[p] = 0;
    if (transform == null) {
      return;
    }
    Object[] m = transform.values;
    if (m[0] != null || m[1] != null || m[2] != null || m[3] != null) {
      return; // more than a move
    }
    positionId[p] = id;
    positionX[p] = Float.intBitsToFloat(asInt(m[4]));
    positionY[p] = Float.intBitsToFloat(asInt(m[5]));
    idAtPosition[positionHash(positionX[p], positionY[p], LOOKUP)] = id;
  }
}
