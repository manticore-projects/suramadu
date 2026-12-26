package org.webswing.server.common.util;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VariableResolverTest {

  private final VariableResolver resolver = new VariableResolver(
      Map.of("user", "joe", "home", "/home/${user}", "loop", "${loop}", "price", "5$")::get);

  @Test
  void replacesVariables() {
    assertEquals("/home/joe/x", resolver.replace("${home}/x"));
    assertEquals("${unknown} joe", resolver.replace("${unknown} ${user}"));
    assertEquals("none", resolver.replace("${unknown:-none}"));
    assertEquals("5$joe", resolver.replace("${price}${user}"));
  }

  @Test
  void escapedVariableStays() {
    assertEquals("${user}", resolver.replace("$${user}"));
  }

  @Test
  void loopIsAnError() {
    assertThrows(IllegalStateException.class, () -> resolver.replace("${loop}"));
  }
}
