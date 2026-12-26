package org.webswing.classloader;

import org.junit.jupiter.api.Test;
import org.webswing.classloader.ClassFilePatcher.MethodName;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class ClassFilePatcherTest {

  /** Contains static and virtual calls behind both kinds of switches and wide instructions. */
  public static class Sample implements IntFunction<String> {
    @Override
    public String apply(int value) {
      long[] wide = new long[value + 300];
      for (int i = 0; i < wide.length; i += 200) {
        wide[i] = i;
      }
      String text = switch (value) {
        case 0 -> "zero";
        case 1 -> "one";
        case 2 -> "two";
        default -> "many";
      };
      switch (value) {
        case -1000 -> text += "a";
        case 70000 -> text += "b";
        default -> text += "c";
      }
      return text.concat("!") + System.getProperty("ClassFilePatcherTest");
    }
  }

  public static String concat(String a, String b) {
    return a + "<" + b + ">";
  }

  public static String getProperty(String name) {
    return "[" + name + "]";
  }

  private static final String THIS = ClassFilePatcherTest.class.getName();
  private static final Map<MethodName, MethodName> REPLACEMENTS =
      Map.of(MethodName.parse("java.lang.String concat (Ljava/lang/String;)Ljava/lang/String;"),
          MethodName
              .parse(THIS + " concat (Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"),
          MethodName.parse("java.lang.System getProperty (Ljava/lang/String;)Ljava/lang/String;"),
          MethodName.parse(THIS + " getProperty (Ljava/lang/String;)Ljava/lang/String;"));

  @Test
  void redirectsStaticAndVirtualCalls() throws Exception {
    byte[] patched = new ClassFilePatcher(bytesOf(Sample.class)).redirect(REPLACEMENTS);
    assertNotNull(patched);
    IntFunction<String> sample = define(patched);
    assertEquals("onec<!>[ClassFilePatcherTest]", sample.apply(1));
    assertEquals("manyc<!>[ClassFilePatcherTest]", sample.apply(7));
  }

  @Test
  void returnsNullIfNothingMatches() throws Exception {
    MethodName other = MethodName.parse("java.lang.System exit (I)V");
    assertNull(new ClassFilePatcher(bytesOf(Sample.class)).redirect(Map.of(other, other)));
  }

  @Test
  void classWithoutTypeTablesStillWorks() throws Exception {
    byte[] patched = new ClassFilePatcher(bytesOf(Sample.class)).removeLocalVariableTypeTables();
    assertEquals("twoc!null", define(patched).apply(2));
  }

  @Test
  void rejectsOtherFiles() {
    assertThrows(IllegalArgumentException.class, () -> new ClassFilePatcher(new byte[100]));
  }

  private static byte[] bytesOf(Class<?> type) throws IOException {
    String file = type.getName().substring(type.getPackageName().length() + 1) + ".class";
    try (InputStream in = type.getResourceAsStream(file)) {
      return in.readAllBytes();
    }
  }

  @SuppressWarnings("unchecked")
  private static IntFunction<String> define(byte[] bytes) throws Exception {
    ClassLoader loader = new ClassLoader(ClassFilePatcherTest.class.getClassLoader()) {
      @Override
      protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        return name.equals(Sample.class.getName()) ? defineClass(name, bytes, 0, bytes.length)
            : super.loadClass(name, resolve);
      }
    };
    return (IntFunction<String>) loader.loadClass(Sample.class.getName()).getConstructor()
        .newInstance();
  }
}
