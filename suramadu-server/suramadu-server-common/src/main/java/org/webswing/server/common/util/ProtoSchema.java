package org.webswing.server.common.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The messages of one {@code .proto} file. The browser code is generated from the same files, which
 * makes them the only definition of the format. Only what these files use is understood: proto2
 * messages, enums, imports and scalar fields.
 */
final class ProtoSchema {

  enum Type {
    BOOL(ProtoReader.VARINT), UINT32(ProtoReader.VARINT), SINT32(ProtoReader.VARINT), SINT64(
        ProtoReader.VARINT), ENUM(ProtoReader.VARINT), FIXED32(ProtoReader.FIXED32), FLOAT(
            ProtoReader.FIXED32), DOUBLE(ProtoReader.FIXED64), STRING(
                ProtoReader.BYTES), BYTES(ProtoReader.BYTES), MESSAGE(ProtoReader.BYTES);

    final int wireType;

    Type(int wireType) {
      this.wireType = wireType;
    }
  }

  /** {@code message} is set for messages, {@code values} for enums. */
  record Field(String name, int number, boolean repeated, boolean required, Type type,
      Message message, Map<String, Integer> values) {
  }

  static final class Message {
    final String name;
    final List<Field> fields = new ArrayList<>();

    Message(String name) {
      this.name = name;
    }

    Field field(String fieldName) {
      for (Field field : fields) {
        if (field.name.equals(fieldName)) {
          return field;
        }
      }
      return null;
    }
  }

  private record PendingField(Message owner, String label, String type, String name, int number) {
  }

  private static final Pattern COMMENT = Pattern.compile("//[^\n]*|/\\*.*?\\*/", Pattern.DOTALL);
  private static final Pattern TOKEN = Pattern.compile("[\\w.]+|\"[^\"]*\"|'[^']*'|\\S");
  private static final Map<String, ProtoSchema> SCHEMAS = new ConcurrentHashMap<>();

  private final Map<String, Message> messages = new HashMap<>();
  private final Map<String, Map<String, Integer>> enums = new HashMap<>();

  private final Map<String, ProtoSchema> imports = new HashMap<>();
  private final List<PendingField> pending = new ArrayList<>();
  private final Matcher tokens;
  private String packageName = "";

  /** @param name file name without extension */
  static ProtoSchema get(String name) {
    ProtoSchema schema = SCHEMAS.get(name);
    if (schema == null) {
      schema = new ProtoSchema(load(name)); // loads its imports, so not in computeIfAbsent
      SCHEMAS.put(name, schema);
    }
    return schema;
  }

  private static String load(String name) {
    String resource = "/proto/" + name + ".proto";
    try (InputStream in = ProtoSchema.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Missing " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  ProtoSchema(String source) {
    tokens = TOKEN.matcher(COMMENT.matcher(source).replaceAll(" "));
    parse();
    for (PendingField field : pending) {
      field.owner.fields.add(resolve(field));
    }
    pending.clear();
  }

  /** A message by its name, nested ones as {@code Outer.Inner}. */
  Message message(String name) {
    Message message = messages.get(name);
    if (message == null) {
      throw new IllegalStateException("Message '" + name + "' is not defined");
    }
    return message;
  }

  private void parse() {
    while (tokens.find()) {
      switch (tokens.group()) {
        case "package" -> packageName = next();
        case "import" -> {
          String file = next();
          ProtoSchema schema = get(file.substring(1, file.lastIndexOf('.')));
          imports.put(schema.packageName, schema);
        }
        case "message" -> parseMessage("");
        case "enum" -> parseEnum("");
        default -> {
          // other statements like syntax and option have no effect on the format
        }
      }
    }
  }

  private void parseMessage(String scope) {
    Message message = new Message(scope + next());
    messages.put(message.name, message);
    expect("{");
    for (String token = next(); !"}".equals(token); token = next()) {
      switch (token) {
        case "message" -> parseMessage(message.name + ".");
        case "enum" -> parseEnum(message.name + ".");
        case "optional", "required", "repeated" -> {
          String type = next();
          String name = next();
          expect("=");
          pending.add(new PendingField(message, token, type, name, Integer.parseInt(next())));
          skipOptions();
        }
        case ";" -> {
          // allowed after a block
        }
        default -> throw new IllegalStateException(
            "'" + token + "' is not supported in message " + message.name);
      }
    }
  }

  private void parseEnum(String scope) {
    String enumName = scope + next();
    Map<String, Integer> values = new HashMap<>();
    expect("{");
    for (String token = next(); !"}".equals(token); token = next()) {
      if (!";".equals(token)) {
        expect("=");
        values.put(token, Integer.parseInt(next()));
        skipOptions();
      }
    }
    enums.put(enumName, values);
  }

  /** Skips options like a default value up to the end of the statement. */
  private void skipOptions() {
    String token = next();
    while (!";".equals(token)) {
      token = next();
    }
  }

  private void expect(String expected) {
    String token = next();
    if (!expected.equals(token)) {
      throw new IllegalStateException("'" + expected + "' expected, but found '" + token + "'");
    }
  }

  private String next() {
    if (!tokens.find()) {
      throw new IllegalStateException("Unexpected end of the schema");
    }
    return tokens.group();
  }

  private Field resolve(PendingField field) {
    Type type = scalar(field.type);
    Message message = null;
    Map<String, Integer> values = null;
    if (type == null) {
      message = findMessage(field);
      type = Type.MESSAGE;
      if (message == null) {
        values = findEnum(field);
        type = Type.ENUM;
      }
      if (message == null && values == null) {
        throw new IllegalStateException(
            "Type '" + field.type + "' of " + field.owner.name + "." + field.name + " is unknown");
      }
    }
    return new Field(field.name, field.number, "repeated".equals(field.label),
        "required".equals(field.label), type, message, values);
  }

  private static Type scalar(String name) {
    return switch (name) {
      case "bool" -> Type.BOOL;
      case "uint32" -> Type.UINT32;
      case "sint32" -> Type.SINT32;
      case "sint64" -> Type.SINT64;
      case "fixed32" -> Type.FIXED32;
      case "float" -> Type.FLOAT;
      case "double" -> Type.DOUBLE;
      case "string" -> Type.STRING;
      case "bytes" -> Type.BYTES;
      default -> null;
    };
  }

  /** Looks for a type like protoc: from the innermost scope outwards, then in the imports. */
  private Message findMessage(PendingField field) {
    for (String scope = field.owner.name + "."; scope != null; scope = outer(scope)) {
      Message message = messages.get(scope + field.type);
      if (message != null) {
        return message;
      }
    }
    ProtoSchema imported = imports.get(qualifier(field.type));
    return imported == null ? null : imported.messages.get(unqualified(field.type));
  }

  private Map<String, Integer> findEnum(PendingField field) {
    for (String scope = field.owner.name + "."; scope != null; scope = outer(scope)) {
      Map<String, Integer> values = enums.get(scope + field.type);
      if (values != null) {
        return values;
      }
    }
    ProtoSchema imported = imports.get(qualifier(field.type));
    return imported == null ? null : imported.enums.get(unqualified(field.type));
  }

  /** "A.B." becomes "A.", then "", then null. */
  private static String outer(String scope) {
    return scope.isEmpty() ? null
        : scope.substring(0, scope.lastIndexOf('.', scope.length() - 2) + 1);
  }

  private static String qualifier(String type) {
    return type.substring(0, Math.max(0, type.indexOf('.')));
  }

  private static String unqualified(String type) {
    return type.substring(type.indexOf('.') + 1);
  }
}
