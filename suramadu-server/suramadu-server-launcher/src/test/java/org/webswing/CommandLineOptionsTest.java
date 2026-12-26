package org.webswing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommandLineOptionsTest {

  @Test
  void acceptsAllNotations() {
    Map<String, String> expected = Map.of("p", "8080");
    assertEquals(expected, parse("-p", "8080"));
    assertEquals(expected, parse("-p8080"));
    assertEquals(expected, parse("--port", "8080"));
    assertEquals(expected, parse("--port=8080"));
    assertEquals(expected, parse("-p", "8080", "-p", "9090"));
    assertEquals(Map.of("p", "1", "pf", "a b"), parse("-pf", "\"a b\"", "ignored", "-p", "1"));
  }

  @Test
  void valueMayStartWithDash() {
    assertEquals(Map.of("pf", "-secret"), parse("-pf", "-secret"));
  }

  @Test
  void reportsMistakes() {
    assertThrows(IllegalArgumentException.class, () -> parse("-x", "1"));
    assertThrows(IllegalArgumentException.class, () -> parse("-p"));
    assertThrows(IllegalArgumentException.class, () -> parse("-p", "-pf", "a"));
  }

  private static Map<String, String> parse(String... args) {
    CommandLineOptions options = new CommandLineOptions();
    options.add("p", "port", "");
    options.add("pf", "propertiesfile", "");
    return options.parse(args);
  }
}
