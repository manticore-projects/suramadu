package org.webswing.server.common.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.webswing.model.adminconsole.in.AdminConsoleFrameMsgIn;
import org.webswing.model.adminconsole.out.AdminConsoleFrameMsgOut;
import org.webswing.model.app.in.ServerToAppFrameMsgIn;
import org.webswing.model.app.out.AppToServerFrameMsgOut;
import org.webswing.model.appframe.in.AppFrameMsgIn;
import org.webswing.model.appframe.out.AppFrameMsgOut;
import org.webswing.model.appframe.out.FileDialogEventMsgOut;
import org.webswing.model.browser.in.BrowserToServerFrameMsgIn;
import org.webswing.model.browser.out.ServerToBrowserFrameMsgOut;
import org.webswing.model.common.in.ConnectionHandshakeMsgIn;
import org.webswing.model.common.in.SimpleEventMsgIn;
import org.webswing.model.common.in.TimestampsMsgIn;
import org.webswing.server.common.model.security.WebswingLoginSessionTokenClaimProto;
import org.webswing.server.common.model.security.WebswingTokenClaimProto;
import org.webswing.server.common.util.ProtoSchema.Type;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtoMapperTest {

  private final ProtoMapper mapper =
      new ProtoMapper(ProtoMapper.PROTO_PACKAGE_SERVER_BROWSER_FRAME);

  @Test
  void everyFieldOfTheModelIsDefined() {
    Set<Class<?>> checked = new HashSet<>();
    check(ProtoMapper.PROTO_PACKAGE_APPFRAME_IN, AppFrameMsgIn.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_APPFRAME_OUT, AppFrameMsgOut.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_SERVER_APP_FRAME, ServerToAppFrameMsgIn.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_SERVER_APP_FRAME, AppToServerFrameMsgOut.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_SERVER_BROWSER_FRAME, BrowserToServerFrameMsgIn.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_SERVER_BROWSER_FRAME, ServerToBrowserFrameMsgOut.class,
        checked);
    check(ProtoMapper.PROTO_PACKAGE_ADMIN_CONSOLE_FRAME, AdminConsoleFrameMsgIn.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_ADMIN_CONSOLE_FRAME, AdminConsoleFrameMsgOut.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_JWT, WebswingTokenClaimProto.class, checked);
    check(ProtoMapper.PROTO_PACKAGE_JWT, WebswingLoginSessionTokenClaimProto.class, checked);
    assertTrue(checked.size() > 80, "only " + checked.size() + " classes");
  }

  private static void check(String schema, Class<?> model, Set<Class<?>> checked) {
    check(model, ProtoSchema.get(schema).message(model.getSimpleName() + "Proto"), checked);
  }

  private static void check(Class<?> model, ProtoSchema.Message message, Set<Class<?>> checked) {
    if (!checked.add(model)) {
      return;
    }
    for (Field field : model.getDeclaredFields()) {
      if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())
          || "dockAction".equals(field.getName())) { // only used inside the application
        continue;
      }
      String name = model.getName() + "." + field.getName();
      ProtoSchema.Field proto = message.field(field.getName());
      assertNotNull(proto, name);
      assertEquals(field.getType() == List.class, proto.repeated(), name);
      Class<?> type = proto.repeated()
          ? (Class<?>) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]
          : field.getType();
      if (proto.type() == Type.MESSAGE) {
        assertTrue(proto.message().name.endsWith(type.getSimpleName() + "Proto"), name);
        check(type, proto.message(), checked);
      } else if (proto.type() == Type.ENUM) {
        for (Object constant : type.getEnumConstants()) {
          assertTrue(proto.values().containsKey(((Enum<?>) constant).name()),
              name + ": " + constant);
        }
      } else {
        assertTrue(javaTypes(proto.type()).contains(type), name + ": " + type);
      }
    }
  }

  private static Set<Class<?>> javaTypes(Type type) {
    return switch (type) {
      case BOOL -> Set.of(boolean.class, Boolean.class);
      case UINT32, SINT32, FIXED32 -> Set.of(int.class, Integer.class);
      case SINT64 -> Set.of(long.class, Long.class);
      case FLOAT -> Set.of(float.class, Float.class);
      case DOUBLE -> Set.of(double.class, Double.class);
      case STRING -> Set.of(String.class);
      default -> Set.of(byte[].class);
    };
  }

  /** The bytes come from protobuf-java 3.25.9, which was used before. */
  @Test
  void bytesAreTheSameAsBefore() throws IOException {
    BrowserToServerFrameMsgIn frame = frame();
    byte[] bytes = mapper.encodeProto(frame);
    assertEquals(GOLDEN, HexFormat.of().formatHex(bytes));

    BrowserToServerFrameMsgIn decoded = mapper.decodeProto(bytes, BrowserToServerFrameMsgIn.class);
    assertArrayEquals(frame.getAppFrameMsgIn(), decoded.getAppFrameMsgIn());
    assertEquals("Grüße €", decoded.getHandshake().getViewId());
    assertEquals(300, decoded.getTimestamps().get(0).getPing());
    assertEquals(SimpleEventMsgIn.SimpleEventType.repaint, decoded.getEvents().get(1).getType());
    assertArrayEquals(bytes, mapper.encodeProto(decoded));
  }

  private static BrowserToServerFrameMsgIn frame() {
    ConnectionHandshakeMsgIn handshake = new ConnectionHandshakeMsgIn();
    handshake.setViewId("Grüße €");
    handshake.setDesktopWidth(-1);
    handshake.setDesktopHeight(1080);
    TimestampsMsgIn timestamps = new TimestampsMsgIn();
    timestamps.setPing(300);
    SimpleEventMsgIn paint = new SimpleEventMsgIn();
    paint.setType(SimpleEventMsgIn.SimpleEventType.paintAck);
    SimpleEventMsgIn repaint = new SimpleEventMsgIn();
    repaint.setType(SimpleEventMsgIn.SimpleEventType.repaint);
    BrowserToServerFrameMsgIn frame = new BrowserToServerFrameMsgIn();
    frame.setHandshake(handshake);
    frame.setTimestamps(List.of(timestamps));
    frame.setEvents(List.of(paint, repaint));
    frame.setAppFrameMsgIn(new byte[] {1, 2, 3});
    return frame;
  }

  @Test
  void lengthOfNestedMessagesCanTakeSeveralBytes() throws IOException {
    for (int length : new int[] {0, 100, 200, 17_000, 3_000_000}) {
      BrowserToServerFrameMsgIn frame = new BrowserToServerFrameMsgIn();
      frame.setHandshake(new ConnectionHandshakeMsgIn());
      frame.getHandshake().setViewId("x".repeat(length));
      byte[] bytes = mapper.encodeProto(frame);
      assertEquals(length, mapper.decodeProto(bytes, BrowserToServerFrameMsgIn.class).getHandshake()
          .getViewId().length());
    }
  }

  @Test
  void emptyMessageIsNull() throws IOException {
    assertNull(mapper.decodeProto(new byte[0], BrowserToServerFrameMsgIn.class));
  }

  @Test
  void unknownFieldsAreSkipped() throws IOException {
    // field 100 as number, 8 bytes, bytes and 4 bytes, then appFrameMsgIn
    byte[] bytes =
        HexFormat.of().parseHex("a00605a1060102030405060708a20602ffffa506010203040a0107");
    assertArrayEquals(new byte[] {7},
        mapper.decodeProto(bytes, BrowserToServerFrameMsgIn.class).getAppFrameMsgIn());
  }

  @ParameterizedTest
  @ValueSource(strings = {"0a", "0a05", "0a0501", "0affffffff0f", "0affffffffffffffffff01",
      "0affffffffffffffffffff01", "00", "03", "1a0220", "a106"})
  void damagedMessageIsRefused(String hex) {
    assertThrows(IOException.class,
        () -> mapper.decodeProto(HexFormat.of().parseHex(hex), BrowserToServerFrameMsgIn.class));
  }

  @Test
  void deepNestingIsRefusedWithoutStackOverflow() {
    byte[] bytes = new byte[0];
    for (int i = 0; i < 20_000; i++) {
      ProtoWriter out = new ProtoWriter();
      out.writeBytes(14, bytes); // WindowMsgOut.internalWindows
      bytes = out.toByteArray();
    }
    byte[] nested = bytes;
    ProtoMapper app = new ProtoMapper(ProtoMapper.PROTO_PACKAGE_APPFRAME_OUT);
    assertThrows(IOException.class,
        () -> app.decodeProto(nested, org.webswing.model.appframe.out.WindowMsgOut.class));
  }

  @Test
  void missingRequiredFieldIsRefused() {
    ProtoMapper app = new ProtoMapper(ProtoMapper.PROTO_PACKAGE_APPFRAME_OUT);
    assertThrows(IOException.class, () -> app.encodeProto(new FileDialogEventMsgOut()));
  }

  private static final String GOLDEN =
      "0a030102031221120b4772c3bcc39f6520e282ac20ffffffff0f28b8083800400070007800800100"
          + "1a0320ac022202080322020804";
}
