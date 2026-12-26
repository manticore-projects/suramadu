package org.webswing.server.common.util;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Replaces <code>${name}</code> in a text.
 * <ul>
 * <li>A value may contain further variables, which are replaced too. A variable which refers to
 * itself is an error.</li>
 * <li><code>${name:-default}</code> gives a default for an unknown variable. Without one, an
 * unknown variable stays in the text as it is.</li>
 * <li><code>$${name}</code> is the escaped form and gives the literal <code>${name}</code>.</li>
 * </ul>
 */
final class VariableResolver {

  private static final String PREFIX = "${";
  private static final String SUFFIX = "}";
  private static final String DEFAULT = ":-";

  private final UnaryOperator<String> lookup;

  /** @param lookup returns the value of a variable or null if it is unknown */
  VariableResolver(UnaryOperator<String> lookup) {
    this.lookup = lookup;
  }

  String replace(String text) {
    if (text == null) {
      return null;
    }
    StringBuilder buffer = new StringBuilder(text);
    replace(buffer, 0, buffer.length(), new ArrayList<>());
    return buffer.toString();
  }

  /** Replaces the variables between start and end, returns the new end. */
  private int replace(StringBuilder buffer, int start, int end, List<String> path) {
    int limit = end;
    int pos = start;
    int textStart = start; // a $ at the end of a value does not escape what follows
    while (true) {
      int open = buffer.indexOf(PREFIX, pos);
      if (open < 0 || open + PREFIX.length() > limit) {
        return limit;
      }
      if (open > textStart && buffer.charAt(open - 1) == '$') {
        // escaped: drop the first $ and go on behind the second one
        buffer.deleteCharAt(open - 1);
        limit--;
        pos = open;
        continue;
      }
      int close = buffer.indexOf(SUFFIX, open + PREFIX.length());
      if (close < 0 || close + SUFFIX.length() > limit) {
        return limit;
      }

      String name = buffer.substring(open + PREFIX.length(), close);
      String value = null;
      int separator = name.indexOf(DEFAULT);
      int nested = name.indexOf(PREFIX);
      if (separator >= 0 && (nested < 0 || separator < nested)) {
        value = name.substring(separator + DEFAULT.length());
        name = name.substring(0, separator);
      }
      if (path.contains(name)) {
        throw new IllegalStateException(
            "Infinite loop in variables: " + String.join("->", path) + "->" + name);
      }

      String found = lookup.apply(name);
      value = found == null ? value : found;
      pos = close + SUFFIX.length();
      if (value != null) {
        buffer.replace(open, pos, value);
        path.add(name);
        int valueEnd = replace(buffer, open, open + value.length(), path);
        path.remove(path.size() - 1);
        limit += valueEnd - pos;
        pos = valueEnd;
        textStart = valueEnd;
      }
    }
  }
}
