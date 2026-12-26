package org.webswing;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Parses the command line of the server. Every option takes exactly one value. Accepted are
 * {@code -p 8080}, {@code -p8080} (one-letter options), {@code --port 8080} and
 * {@code --port=8080}. If an option is given more than once, the first one counts. Arguments which
 * are not options are ignored.
 */
final class CommandLineOptions {

  private final Map<String, String> names = new HashMap<>();
  private final Map<String, String> help = new LinkedHashMap<>();

  /**
   * @param name short name, also the key of the parsed value
   * @param longName long name or null
   * @param description text for the usage message
   */
  void add(String name, String longName, String description) {
    names.put(name, name);
    if (longName != null) {
      names.put(longName, name);
    }
    help.put("-" + name + (longName == null ? "" : ",--" + longName) + " <arg>", description);
  }

  /**
   * @return the values by short option name
   * @throws IllegalArgumentException for an unknown option or a missing value
   */
  Map<String, String> parse(String[] args) {
    Map<String, String> values = new HashMap<>();
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      if (arg.equals("--")) {
        break;
      }
      if (!arg.startsWith("-") || arg.equals("-")) {
        continue;
      }

      String name = nameOf(arg);
      String value = null;
      if (name == null && arg.startsWith("--") && arg.indexOf('=') > 0) {
        name = nameOf(arg.substring(0, arg.indexOf('=')));
        value = arg.substring(arg.indexOf('=') + 1);
      } else if (name == null && !arg.startsWith("--")) {
        name = nameOf(arg.substring(0, 2));
        value = arg.substring(2);
      }
      if (name == null) {
        throw new IllegalArgumentException("Unrecognized option: " + arg);
      }
      if (value == null) {
        if (i + 1 >= args.length || (args[i + 1].startsWith("-") && nameOf(args[i + 1]) != null)) {
          throw new IllegalArgumentException("Missing argument for option: " + arg);
        }
        value = args[++i];
      }
      values.putIfAbsent(name, stripQuotes(value));
    }
    return values;
  }

  String usage(String command) {
    int width = help.keySet().stream().mapToInt(String::length).max().orElse(0) + 3;
    StringBuilder text = new StringBuilder("usage: " + command);
    help.forEach((option, description) -> text.append(System.lineSeparator()).append(' ')
        .append(option).append(" ".repeat(width - option.length())).append(description));
    return text.toString();
  }

  private String nameOf(String arg) {
    return names.get(arg.replaceFirst("^--?", ""));
  }

  private static String stripQuotes(String value) {
    String result = value.startsWith("\"") ? value.substring(1) : value;
    return result.endsWith("\"") ? result.substring(0, result.length() - 1) : result;
  }
}
