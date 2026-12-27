package org.webswing.server.api.services.websocket.wire;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The message definitions both ends of the wire format work with. They are generated from the
 * {@code .proto} files by {@code npm run wire-schema}; browser and server must use the same ones,
 * which is given because they ship in one WAR.
 *
 * <p>
 * One message per line: {@code Name{number type[*] name,...}}. Types: {@code u} unsigned or int32,
 * {@code i} sint32, {@code t} bool, {@code e} enum, {@code f} float, {@code x} fixed32, {@code s}
 * string, {@code b} bytes, {@code :Name} message, {@code !Name} message that Protobuf carries
 * inside a bytes field; {@code *} marks repeated fields.
 */
final class WireSchema {

  /** Fields that need special treatment. */
  enum Role {
    NONE, X, Y, POINTS, START_TIMESTAMP, SEND_TIMESTAMP, PICTURE
  }

  static final class Field {
    Role role;
    int id;
    int number;
    char type;
    boolean repeated;
    String name;
    Message message;
  }

  static final class Message {
    int id;
    String name;
    Field[] fields;

    int indexOf(int number) {
      for (int i = 0; i < fields.length; i++) {
        if (fields[i].number == number) {
          return i;
        }
      }
      return -1;
    }
  }

  private static final Map<String, Message> MESSAGES = load();

  static Message message(String name) {
    return MESSAGES.get(name);
  }

  static Iterable<Message> messages() {
    return MESSAGES.values();
  }

  private static Map<String, Message> load() {
    List<String> lines;
    try (InputStream in = WireSchema.class.getResourceAsStream("wire-schema.txt")) {
      lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    Map<String, Message> result = new LinkedHashMap<>();
    for (String line : lines) {
      Message message = new Message();
      message.id = result.size();
      message.name = line.substring(0, line.indexOf('{'));
      result.put(message.name, message);
    }
    int id = 1;
    for (String line : lines) {
      Message message = result.get(line.substring(0, line.indexOf('{')));
      String body = line.substring(line.indexOf('{') + 1, line.length() - 1);
      String[] parts = body.isEmpty() ? new String[0] : body.split(",");
      message.fields = new Field[parts.length];
      for (int i = 0; i < parts.length; i++) {
        String[] part = parts[i].split(" ");
        Field field = new Field();
        field.id = id++;
        field.number = Integer.parseInt(part[0]);
        field.repeated = part[1].endsWith("*");
        String type = field.repeated ? part[1].substring(0, part[1].length() - 1) : part[1];
        field.type = type.charAt(0);
        if (field.type == ':' || field.type == '!') {
          field.type = ':';
          field.message = result.get(type.substring(1));
        }
        field.name = part[2];
        field.role = switch (field.name) {
          case "m02" -> Role.X;
          case "m12" -> Role.Y;
          case "points" -> Role.POINTS;
          case "startTimestamp" -> Role.START_TIMESTAMP;
          case "sendTimestamp" -> Role.SEND_TIMESTAMP;
          case "data" -> message.name.equals("ImageProto") || message.name.equals("GlyphProto")
              ? Role.PICTURE
              : Role.NONE;
          default -> Role.NONE;
        };
        message.fields[i] = field;
      }
    }
    return result;
  }

  private WireSchema() {}
}
