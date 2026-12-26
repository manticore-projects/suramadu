package org.webswing.server.common.util;

import java.util.Arrays;
import java.util.List;

/** String helpers which accept null. */
public final class StringUtil {

  private StringUtil() {}

  public static boolean isEmpty(CharSequence value) {
    return value == null || value.length() == 0;
  }

  public static boolean isNotEmpty(CharSequence value) {
    return !isEmpty(value);
  }

  /** True for null, an empty string or white space only. */
  public static boolean isBlank(CharSequence value) {
    return value == null || value.chars().allMatch(Character::isWhitespace);
  }

  public static boolean isNotBlank(CharSequence value) {
    return !isBlank(value);
  }

  public static String defaultIfBlank(String value, String defaultValue) {
    return isBlank(value) ? defaultValue : value;
  }

  /** Splits a comma separated list, trims the elements and leaves out empty ones. */
  public static List<String> splitList(String value) {
    return Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
  }

  /** Escapes a string for a Java source or properties file; the result is plain ASCII. */
  public static String escapeJava(String value) {
    StringBuilder result = new StringBuilder(value.length() + 16);
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> result.append("\\\"");
        case '\\' -> result.append("\\\\");
        case '\b' -> result.append("\\b");
        case '\n' -> result.append("\\n");
        case '\t' -> result.append("\\t");
        case '\f' -> result.append("\\f");
        case '\r' -> result.append("\\r");
        default -> {
          if (c < ' ' || c > 0x7f) {
            result.append(String.format("\\u%04X", (int) c));
          } else {
            result.append(c);
          }
        }
      }
    }
    return result.toString();
  }
}
