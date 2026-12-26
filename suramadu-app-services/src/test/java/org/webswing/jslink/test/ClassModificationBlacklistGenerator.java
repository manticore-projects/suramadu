package org.webswing.jslink.test;

import org.webswing.Constants;
import org.webswing.classloader.ClassModificationRegister;
import org.webswing.classloader.SwingClassloader;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public class ClassModificationBlacklistGenerator {
  public static void main(String[] args) throws IOException {
    System.setProperty(Constants.SWING_START_SYS_PROP_CLASS_MODIFICATION_BLACKLIST,
        "test.unmodified_classes");
    ClassModificationRegister register = new ClassModificationRegister();
    for (String c : findClasses()) {
      try {
        Class<?> clazz =
            Class.forName(c, false, ClassModificationBlacklistGenerator.class.getClassLoader());
        boolean modified = SwingClassloader.isModified(clazz);
        register.setModificationState(c, modified);
        if (modified) {
          System.out.println(c + " will be modified.");
        }
      } catch (Exception | LinkageError e) {
        e.printStackTrace();
      }
    }
  }

  /** Returns the names of all classes in the class path. */
  private static List<String> findClasses() throws IOException {
    List<String> result = new ArrayList<>();
    for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
      Path path = Path.of(entry);
      if (Files.isDirectory(path)) {
        addClasses(path, result);
      } else if (Files.isRegularFile(path)) {
        try (FileSystem jar =
            FileSystems.newFileSystem(URI.create("jar:" + path.toUri()), Map.of())) {
          addClasses(jar.getPath("/"), result);
        }
      }
    }
    return result;
  }

  private static void addClasses(Path root, List<String> target) throws IOException {
    try (Stream<Path> files = Files.walk(root)) {
      files.map(file -> root.relativize(file).toString().replace(File.separatorChar, '/'))
          .filter(name -> name.endsWith(".class") && !name.startsWith("META-INF")
              && !name.endsWith("-info.class"))
          .map(name -> name.substring(0, name.length() - 6).replace('/', '.')).forEach(target::add);
    }
  }
}
