package org.webswing.server.services.security.modules;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HtmlTemplateTest {

  @Test
  void escapesValues() throws IOException {
    Map<String, String> user = Map.of("name", "<b a='1'>&\"");
    assertEquals("&lt;b a&#61;&#39;1&#39;&gt;&amp;&quot;", render("{{name}}", user));
    assertEquals("<b a='1'>&\"", render("{{{name}}}", user));
    assertEquals("", render("{{missing}}", user));
  }

  @Test
  void sections() throws IOException {
    String template = "{{#error}}\n<p>{{error}}</p>\n{{/error}}\n{{^error}}ok{{/error}}";
    assertEquals("ok", render(template, Map.of()));
    assertEquals("<p>bad</p>\n", render(template, Map.of("error", "bad")));
    assertEquals("a,b,", render("{{#list}}{{.}},{{/list}}", Map.of("list", List.of("a", "b"))));
  }

  @Test
  void lastVariablesWin() throws IOException {
    assertEquals("2", render("{{x}}", null, Map.of("x", "1"), Map.of("x", "2")));
  }

  @Test
  void reportsMistakes() {
    assertThrows(IOException.class, () -> render("{{#a}}"));
    assertThrows(IOException.class, () -> render("{{/a}}"));
    assertThrows(IOException.class, () -> render("{{a"));
  }

  private static String render(String template, Object... variables) throws IOException {
    StringWriter result = new StringWriter();
    new HtmlTemplate("test.html", name -> template).render(result, variables);
    return result.toString();
  }
}
