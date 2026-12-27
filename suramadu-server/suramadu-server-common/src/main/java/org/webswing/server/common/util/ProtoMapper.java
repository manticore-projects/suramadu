package org.webswing.server.common.util;

import org.webswing.model.CommonMsg;
import org.webswing.server.common.util.ProtoSchema.Message;

import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Converts the model classes to the Protobuf binary format and back. A class belongs to the message
 * with the same name and the suffix {@code Proto}, a field to the one with the same name. The
 * messages are defined in the {@code .proto} files, see {@link ProtoSchema}.
 */
public class ProtoMapper {

  // names of the .proto files
  public static final String PROTO_PACKAGE_APPFRAME_IN = "AppFrameProtoIn";
  public static final String PROTO_PACKAGE_APPFRAME_OUT = "AppFrameProtoOut";
  public static final String PROTO_PACKAGE_SERVER_APP_FRAME = "ServerAppFrameProto";
  public static final String PROTO_PACKAGE_SERVER_BROWSER_FRAME = "ServerBrowserFrameProto";
  public static final String PROTO_PACKAGE_ADMIN_CONSOLE_FRAME = "AdminConsoleProto";
  public static final String PROTO_PACKAGE_JWT = "jwt";

  private static final String PROTO_PACKAGE_SERVER_COMMON = "CommonProto";

  /** Protects the stack, messages from the browser can be nested to any depth. */
  private static final int MAX_DEPTH = 100;

  private record Key(Class<?> model, Message message) {
  }

  /**
   * A field of a message together with the field of the model class. One of them can be missing,
   * which is an error as soon as it has a value.
   */
  private record Binding(ProtoSchema.Field proto, Field field, Class<?> type) {
  }

  private static final Map<Key, Binding[]> BINDINGS = new ConcurrentHashMap<>();

  private final String encodeSchema;
  private final String decodeSchema;

  public ProtoMapper(String schema) {
    this(schema, schema);
  }

  public ProtoMapper(String encodeSchema, String decodeSchema) {
    this.encodeSchema = encodeSchema;
    this.decodeSchema = decodeSchema;
  }

  public byte[] encodeProto(Serializable msg) throws IOException {
    try {
      ProtoWriter out = new ProtoWriter();
      encodeMessage(out, msg, message(msg.getClass(), encodeSchema));
      return out.toByteArray();
    } catch (Exception e) {
      throw new IOException("encoding " + msg.getClass() + " to ProtoBuffer format failed!", e);
    }
  }

  public <T> T decodeProto(byte[] bytes, Class<T> msgInClass) throws IOException {
    if (bytes == null || bytes.length == 0) {
      return null;
    }
    try {
      T result = msgInClass.getDeclaredConstructor().newInstance();
      decodeMessage(new ProtoReader(bytes), result, message(msgInClass, decodeSchema), 0,
          false);
      return result;
    } catch (Exception e) {
      throw new IOException("decoding " + msgInClass + " from ProtoBuffer format failed!", e);
    }
  }

  private static Message message(Class<?> model, String schema) {
    String name = model.getName().substring(model.getName().lastIndexOf('.') + 1);
    return ProtoSchema
        .get(CommonMsg.class.isAssignableFrom(model) ? PROTO_PACKAGE_SERVER_COMMON : schema)
        .message(name.replace("$", "Proto.") + "Proto");
  }

  // ─── Encode ─────────────────────────────────────────────────────────

  private static void encodeMessage(ProtoWriter out, Object msg, Message message)
      throws IOException, IllegalAccessException {
    for (Binding binding : bindings(msg.getClass(), message)) {
      Object value = binding.field == null ? null : binding.field.get(msg);
      if (binding.proto == null) {
        if (value != null) {
          throw new IOException(
              "Field '" + binding.field.getName() + "' not found in " + message.name);
        }
      } else if (value == null) {
        if (binding.proto.required()) {
          throw missing(binding.proto, message);
        }
      } else if (binding.proto.repeated()) {
        for (Object element : (Collection<?>) value) {
          encodeValue(out, binding.proto, element);
        }
      } else {
        encodeValue(out, binding.proto, value);
      }
    }
  }

  private static void encodeValue(ProtoWriter out, ProtoSchema.Field proto, Object value)
      throws IOException, IllegalAccessException {
    int number = proto.number();
    switch (proto.type()) {
      case MESSAGE -> {
        int start = out.beginMessage(number);
        encodeMessage(out, value, proto.message());
        out.endMessage(start);
      }
      case STRING -> out.writeString(number, (String) value);
      case BYTES -> out.writeBytes(number, (byte[]) value);
      default -> {
        out.writeTag(number, proto.type().wireType);
        encodeNumber(out, proto, value);
      }
    }
  }

  private static void encodeNumber(ProtoWriter out, ProtoSchema.Field proto, Object value)
      throws IOException {
    switch (proto.type()) {
      case BOOL -> out.writeVarint((Boolean) value ? 1 : 0);
      case UINT32 -> out.writeVarint((Integer) value & 0xffffffffL);
      case SINT32 -> {
        int number = (Integer) value;
        out.writeVarint((number << 1 ^ number >> 31) & 0xffffffffL);
      }
      case SINT64 -> {
        long number = (Long) value;
        out.writeVarint(number << 1 ^ number >> 63);
      }
      case ENUM -> {
        Integer number = proto.values().get(((Enum<?>) value).name());
        if (number == null) {
          throw new IOException("'" + value + "' is not a value of " + proto.name());
        }
        out.writeVarint(number);
      }
      case FIXED32 -> out.writeFixed32((Integer) value);
      case FLOAT -> out.writeFixed32(Float.floatToRawIntBits((Float) value));
      case DOUBLE -> out.writeFixed64(Double.doubleToRawLongBits((Double) value));
      default -> throw new IllegalStateException(proto.type() + " is not a number");
    }
  }

  // ─── Decode ─────────────────────────────────────────────────────────

  /** @param merge the result already has values from an earlier part of the same message */
  private static void decodeMessage(ProtoReader in, Object result, Message message, int depth,
      boolean merge) throws IOException, ReflectiveOperationException {
    if (depth > MAX_DEPTH) {
      throw new IOException("Messages are nested too deep");
    }
    Binding[] bindings = bindings(result.getClass(), message);
    boolean[] found = new boolean[bindings.length];
    for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
      int index = indexOf(bindings, ProtoReader.field(tag));
      if (index < 0 || !fits(bindings[index].proto, ProtoReader.wireType(tag))) {
        in.skipField(tag);
        continue;
      }
      Binding binding = bindings[index];
      if (binding.field == null) {
        throw new NoSuchFieldException(binding.proto.name() + " in " + result.getClass());
      }
      // a field can come several times: lists are continued and the parts of a message put together
      Object previous = found[index] || merge ? binding.field.get(result) : null;
      Object value = binding.proto.repeated()
          ? decodeList(in, ProtoReader.wireType(tag), binding, previous, depth)
          : decodeValue(in, binding, previous, depth);
      if (value != null) {
        binding.field.set(result, value);
        found[index] = true;
      }
    }
    for (int i = 0; i < bindings.length; i++) {
      if (bindings[i].proto != null && bindings[i].proto.required() && !found[i]
          && !merge) {
        throw missing(bindings[i].proto, message);
      }
    }
  }

  /** Fields that are not encoded as defined are treated like unknown ones. */
  private static boolean fits(ProtoSchema.Field proto, int wireType) {
    return wireType == proto.type().wireType || isPacked(proto, wireType);
  }

  /** Numbers of a list can be sent together, without a tag for each of them. */
  private static boolean isPacked(ProtoSchema.Field proto, int wireType) {
    return proto.repeated() && wireType == ProtoReader.BYTES
        && proto.type().wireType != ProtoReader.BYTES;
  }

  private static Object decodeList(ProtoReader in, int wireType, Binding binding, Object previous,
      int depth) throws IOException, ReflectiveOperationException {
    @SuppressWarnings("unchecked")
    List<Object> list = previous == null ? new ArrayList<>() : (List<Object>) previous;
    if (isPacked(binding.proto, wireType)) {
      ProtoReader values = in.readMessage();
      while (values.hasMore()) {
        addIfKnown(list, decodeValue(values, binding, null, depth));
      }
    } else {
      addIfKnown(list, decodeValue(in, binding, null, depth));
    }
    return list.isEmpty() ? null : list;
  }

  private static void addIfKnown(List<Object> list, Object value) {
    if (value != null) {
      list.add(value);
    }
  }

  /** Returns null for the value of an enum that this version does not know. */
  private static Object decodeValue(ProtoReader in, Binding binding, Object previous, int depth)
      throws IOException, ReflectiveOperationException {
    return switch (binding.proto.type()) {
      case MESSAGE -> {
        Object message =
            previous != null ? previous : binding.type.getDeclaredConstructor().newInstance();
        decodeMessage(in.readMessage(), message, binding.proto.message(), depth + 1,
            previous != null);
        yield message;
      }
      case STRING -> in.readString();
      case BYTES -> in.readBytes();
      case BOOL -> in.readVarint() != 0;
      case UINT32 -> (int) in.readVarint();
      case SINT32 -> {
        int number = (int) in.readVarint();
        yield number >>> 1 ^ -(number & 1);
      }
      case SINT64 -> {
        long number = in.readVarint();
        yield number >>> 1 ^ -(number & 1);
      }
      case ENUM -> decodeEnum((int) in.readVarint(), binding);
      case FIXED32 -> in.readFixed32();
      case FLOAT -> Float.intBitsToFloat(in.readFixed32());
      case DOUBLE -> Double.longBitsToDouble(in.readFixed64());
    };
  }

  private static Object decodeEnum(int number, Binding binding) {
    for (Object constant : binding.type.getEnumConstants()) {
      Integer value = binding.proto.values().get(((Enum<?>) constant).name());
      if (value != null && value == number) {
        return constant;
      }
    }
    return null;
  }

  // ─── Model classes ──────────────────────────────────────────────────

  private static int indexOf(Binding[] bindings, int number) {
    for (int i = 0; i < bindings.length; i++) {
      if (bindings[i].proto != null && bindings[i].proto.number() == number) {
        return i;
      }
    }
    return -1;
  }

  private static Binding[] bindings(Class<?> model, Message message) throws IOException {
    Key key = new Key(model, message);
    Binding[] bindings = BINDINGS.get(key);
    if (bindings == null) {
      bindings = bind(model, message);
      BINDINGS.put(key, bindings);
    }
    return bindings;
  }

  private static Binding[] bind(Class<?> model, Message message) throws IOException {
    List<Binding> bindings = new ArrayList<>();
    for (Field field : model.getDeclaredFields()) {
      int modifiers = field.getModifiers();
      if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers)) {
        continue;
      }
      field.setAccessible(true);
      ProtoSchema.Field proto = message.field(field.getName());
      bindings.add(
          new Binding(proto, field, proto == null ? null : valueType(model, field, proto)));
    }
    for (ProtoSchema.Field proto : message.fields) {
      if (bindings.stream().noneMatch(b -> b.proto == proto)) {
        bindings.add(new Binding(proto, null, null));
      }
    }
    bindings.sort(Comparator.comparingInt(b -> b.proto == null ? 0 : b.proto.number()));
    return bindings.toArray(Binding[]::new);
  }

  private static Class<?> valueType(Class<?> model, Field field, ProtoSchema.Field proto)
      throws IOException {
    if (!proto.repeated()) {
      return field.getType();
    }
    if (field.getType() == List.class
        && field.getGenericType() instanceof ParameterizedType list) {
      return (Class<?>) list.getActualTypeArguments()[0];
    }
    throw new IOException(
        "Field '" + field.getName() + "' of " + model + " has to be List with generics type!");
  }

  private static IOException missing(ProtoSchema.Field proto, Message message) {
    return new IOException(
        "Required field '" + proto.name() + "' of " + message.name + " is not set");
  }
}
