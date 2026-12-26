package org.webswing.server.services.security.modules;

import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Mustache style templates for the login pages. Supported tags:
 * <ul>
 * <li><code>{{name}}</code> value, HTML escaped; a dotted name descends into objects</li>
 * <li><code>{{{name}}}</code> or <code>{{&amp;name}}</code> value as it is</li>
 * <li><code>{{#name}}..{{/name}}</code> section: skipped for a missing, false or empty value,
 * repeated for each element of a list</li>
 * <li><code>{{^name}}..{{/name}}</code> the opposite of a section</li>
 * <li><code>{{>name}}</code> includes another template</li>
 * <li><code>{{! comment}}</code></li>
 * </ul>
 * Values are looked up in maps, public methods (<code>name()</code>, <code>getName()</code>,
 * <code>isName()</code>) and public fields. A name without a value renders as nothing.
 */
final class HtmlTemplate {

  @FunctionalInterface
  interface Loader {
    /** Returns the text of a template. */
    String load(String name) throws IOException;
  }

  @FunctionalInterface
  private interface Node {
    void render(Writer out, List<Object> scopes) throws IOException;
  }

  private final String name;
  private final String text;
  private final Loader loader;
  private final List<Node> nodes = new ArrayList<>();
  private int pos;

  HtmlTemplate(String name, Loader loader) throws IOException {
    this.name = name;
    this.loader = loader;
    this.text = loader.load(name);
    parse(nodes, null);
  }

  /**
   * @param out receives the result
   * @param variables maps or objects; if several have a value, then the last one counts
   */
  void render(Writer out, Object... variables) throws IOException {
    render(nodes, out, new ArrayList<>(Arrays.asList(variables)));
  }

  private static void render(List<Node> nodes, Writer out, List<Object> scopes) throws IOException {
    for (Node node : nodes) {
      node.render(out, scopes);
    }
  }

  // ─── Parser ────────────────────────────────────────────────────────

  private void parse(List<Node> target, String section) throws IOException {
    while (true) {
      int start = text.indexOf("{{", pos);
      if (start < 0) {
        if (section != null) {
          throw error("Section is not closed: " + section);
        }
        addText(target, text.substring(pos));
        pos = text.length();
        return;
      }

      boolean raw = text.startsWith("{{{", start);
      String closing = raw ? "}}}" : "}}";
      int end = text.indexOf(closing, start);
      if (end < 0) {
        throw error("Tag is not closed: " + text.substring(start).lines().findFirst().orElse(""));
      }
      String tag = text.substring(start + closing.length(), end).trim();
      end += closing.length();
      char type = raw || tag.isEmpty() ? '{' : tag.charAt(0);
      String key = raw || "&#^/>!=".indexOf(type) < 0 ? tag : tag.substring(1).trim();

      // A line which holds nothing but a section, include or comment tag leaves no blank line
      int before = pos;
      int textEnd = start;
      if (!raw && "#^/>!".indexOf(type) >= 0) {
        int lineStart = text.lastIndexOf('\n', start - 1) + 1;
        int lineEnd = text.indexOf('\n', end);
        lineEnd = lineEnd < 0 ? text.length() : lineEnd + 1;
        if (lineStart >= before && text.substring(lineStart, start).isBlank()
            && text.substring(end, lineEnd).isBlank()) {
          textEnd = lineStart;
          end = lineEnd;
        }
      }
      addText(target, text.substring(before, textEnd));
      pos = end;

      switch (raw ? '&' : type) {
        case '&' -> target.add((out, scopes) -> write(out, find(key, scopes), false));
        case '#' -> target.add(section(key));
        case '^' -> {
          List<Node> body = new ArrayList<>();
          parse(body, key);
          target.add((out, scopes) -> {
            if (elements(find(key, scopes)).isEmpty()) {
              render(body, out, scopes);
            }
          });
        }
        case '/' -> {
          if (!key.equals(section)) {
            throw error("Unexpected end of section: " + key);
          }
          return;
        }
        case '>' -> {
          int dot = name.lastIndexOf('.');
          HtmlTemplate partial = new HtmlTemplate(
              key.contains(".") || dot < 0 ? key : key + name.substring(dot), loader);
          target.add((out, scopes) -> render(partial.nodes, out, scopes));
        }
        case '!' -> {
          // comment
        }
        case '=' -> throw error("Other delimiters are not supported: " + tag);
        default -> target.add((out, scopes) -> write(out, find(key, scopes), true));
      }
    }
  }

  private Node section(String key) throws IOException {
    List<Node> body = new ArrayList<>();
    parse(body, key);
    return (out, scopes) -> {
      for (Object element : elements(find(key, scopes))) {
        scopes.add(element);
        render(body, out, scopes);
        scopes.remove(scopes.size() - 1);
      }
    };
  }

  private static void addText(List<Node> target, String value) {
    if (!value.isEmpty()) {
      target.add((out, scopes) -> out.write(value));
    }
  }

  private IOException error(String message) {
    return new IOException("Template " + name + ": " + message);
  }

  // ─── Values ────────────────────────────────────────────────────────

  private static List<?> elements(Object value) {
    if (value == null || Boolean.FALSE.equals(value) || "".equals(value)) {
      return List.of();
    }
    if (value instanceof Iterable<?> iterable) {
      List<Object> result = new ArrayList<>();
      iterable.forEach(result::add);
      return result;
    }
    if (value.getClass().isArray()) {
      List<Object> result = new ArrayList<>();
      for (int i = 0; i < Array.getLength(value); i++) {
        result.add(Array.get(value, i));
      }
      return result;
    }
    return List.of(value);
  }

  private static Object find(String key, List<Object> scopes) {
    if (".".equals(key)) {
      return scopes.isEmpty() ? null : scopes.get(scopes.size() - 1);
    }
    String[] path = key.split("\\.");
    for (int i = scopes.size() - 1; i >= 0; i--) {
      Object value = scopes.get(i);
      for (String step : path) {
        value = value == null ? null : property(value, step);
      }
      if (value != null) {
        return value;
      }
    }
    return null;
  }

  private static Object property(Object object, String key) {
    if (object instanceof Map<?, ?> map) {
      return map.get(key);
    }
    if (key.isEmpty()) {
      return null;
    }
    Class<?> type = object.getClass();
    String suffix = Character.toUpperCase(key.charAt(0)) + key.substring(1);
    for (String getter : new String[] {key, "get" + suffix, "is" + suffix}) {
      try {
        Method method = type.getMethod(getter);
        if (method.getReturnType() != void.class) {
          method.trySetAccessible();
          return method.invoke(object);
        }
      } catch (ReflectiveOperationException e) {
        // try the next one
      }
    }
    try {
      Field field = type.getField(key);
      field.trySetAccessible();
      return field.get(object);
    } catch (ReflectiveOperationException e) {
      return null;
    }
  }

  private static void write(Writer out, Object value, boolean escape) throws IOException {
    if (value == null) {
      return;
    }
    String string = value.toString();
    if (!escape) {
      out.write(string);
      return;
    }
    for (int i = 0; i < string.length(); i++) {
      char c = string.charAt(i);
      switch (c) {
        case '&' -> out.write("&amp;");
        case '<' -> out.write("&lt;");
        case '>' -> out.write("&gt;");
        case '"' -> out.write("&quot;");
        default -> {
          if (c < ' ' || c == '\'' || c == '`' || c == '=') {
            out.write("&#" + (int) c + ";");
          } else {
            out.write(c);
          }
        }
      }
    }
  }
}
