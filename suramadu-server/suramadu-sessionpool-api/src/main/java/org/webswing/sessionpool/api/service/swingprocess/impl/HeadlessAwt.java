package org.webswing.sessionpool.api.service.swingprocess.impl;

import main.Main;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Lets applications run without {@code libawt_xawt.so}: headless Java runtimes do not have it, and
 * on hosts without the X11 client libraries (such as slim containers) it cannot be loaded.
 * <p>
 * Applications need {@code java.awt.headless=false} to open windows, and the JDK then insists on
 * its X11 library. Suramadu replaces everything X11 does, except for a few native methods of the
 * AWT classes themselves. They only prepare that library or are empty on Linux, so this class
 * creates copies of these classes with empty methods instead. The copies are made from the runtime
 * the application is going to use, hence they fit every JDK version.
 * <p>
 * The other half is in the patched {@code java.awt.GraphicsEnvironment}: with
 * {@value #HEADLESS_LIBRARY_PROPERTY} it makes the JDK load {@code libawt_headless.so}.
 */
final class HeadlessAwt {
  private static final Logger log = LoggerFactory.getLogger(HeadlessAwt.class);

  /** Set for the application JVM, read by the patched GraphicsEnvironment. */
  static final String HEADLESS_LIBRARY_PROPERTY = "webswing.awt.headlessLibrary";
  /**
   * Optional server setting: {@code true} always uses the headless library, {@code false} never. By
   * default it is used if the other one is missing or cannot be loaded.
   */
  private static final String MODE_PROPERTY = "webswing.awt.useHeadlessLibrary";

  /** All classes with native methods that exist in libawt_xawt.so only (JDK 17 to 25). */
  private static final List<String> CLASSES = List.of("java/awt/AWTEvent", "java/awt/Button",
      "java/awt/Checkbox", "java/awt/Component", "java/awt/Container", "java/awt/Cursor",
      "java/awt/Dialog", "java/awt/Event", "java/awt/FileDialog", "java/awt/Frame",
      "java/awt/Insets", "java/awt/KeyboardFocusManager", "java/awt/Menu", "java/awt/MenuComponent",
      "java/awt/MenuItem", "java/awt/ScrollPane", "java/awt/Scrollbar", "java/awt/TextArea",
      "java/awt/TextField", "java/awt/TrayIcon", "java/awt/Window", "java/awt/event/InputEvent",
      "java/awt/event/KeyEvent", "sun/awt/SunToolkit");

  private static final int ACC_NATIVE = 0x0100;

  /** Patch directory by runtime, {@code null} for a runtime that does not need one. */
  private static final Map<String, Path> PATCHES = new HashMap<>();
  private static final long PROBE_TIMEOUT_SECONDS = 20;
  private static final int PROBE_NOT_LOADABLE = 3;

  private HeadlessAwt() {}

  /**
   * @param javaExecutable the java command that will run the application
   * @return directory with the patched classes, or {@code null} if the runtime does not need them
   */
  static synchronized Path patchFor(String javaExecutable) {
    String mode = System.getProperty(MODE_PROPERTY, "auto");
    if ("false".equalsIgnoreCase(mode)) {
      return null;
    }
    try {
      Path bin = Path.of(javaExecutable).toRealPath().getParent();
      Path lib = bin.resolveSibling("lib");
      Path modules = lib.resolve("modules");
      if (!Files.exists(lib.resolve("libawt_headless.so")) || !Files.exists(modules)) {
        return null; // not Linux, or not a runtime this class knows
      }
      // the runtime may be updated while the server keeps running
      String key = lib + "|" + Files.size(modules) + "|" + Files.getLastModifiedTime(modules);
      Path patch = PATCHES.get(key);
      if (PATCHES.containsKey(key) && (patch == null || Files.isDirectory(patch))) {
        return patch;
      }
      if ("true".equalsIgnoreCase(mode) || !Files.exists(lib.resolve("libawt_xawt.so"))
          || !isLoadable(javaExecutable)) {
        patch = createPatch(lib.getParent());
        log.info("Using the headless AWT library of [{}], patched classes are in [{}].",
            lib.getParent(), patch);
      } else {
        patch = null;
      }
      PATCHES.put(key, patch);
      return patch;
    } catch (IOException | RuntimeException e) {
      log.error("Could not prepare the headless Java runtime [{}]. The application needs a runtime"
          + " with libawt_xawt.so instead.", javaExecutable, e);
      return null;
    }
  }

  /**
   * Asks the runtime itself, once: only the dynamic linker knows whether all libraries are there.
   */
  private static boolean isLoadable(String javaExecutable) throws IOException {
    String classPath;
    try {
      classPath =
          Path.of(HeadlessAwt.class.getProtectionDomain().getCodeSource().getLocation().toURI())
              .toString();
    } catch (URISyntaxException e) {
      throw new IOException(e);
    }
    Process process = new ProcessBuilder(javaExecutable, "-Djava.awt.headless=false", "-cp",
        classPath, Probe.class.getName()).redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    try {
      if (process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        return process.exitValue() != PROBE_NOT_LOADABLE;
      }
      process.destroyForcibly();
    } catch (InterruptedException e) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
    }
    return true; // unclear, so leave everything as it is
  }

  /** Runs in a JVM of its own. Loads the AWT libraries, but opens no display connection. */
  static final class Probe {
    public static void main(String[] args) {
      try {
        Class.forName("java.awt.Toolkit");
      } catch (LinkageError e) {
        System.exit(PROBE_NOT_LOADABLE);
      } catch (ClassNotFoundException e) {
        System.exit(1);
      }
      System.exit(0);
    }
  }

  private static Path createPatch(Path javaHome) throws IOException {
    File tempDir = Main.getTempDir();
    Path target = Files.createTempDirectory(tempDir.toPath(), "awt-headless-");
    try (FileSystem jrt =
        FileSystems.newFileSystem(URI.create("jrt:/"), Map.of("java.home", javaHome.toString()))) {
      for (String name : CLASSES) {
        Path source = jrt.getPath("/modules/java.desktop/" + name + ".class");
        if (Files.exists(source)) {
          Path file = target.resolve(name + ".class");
          Files.createDirectories(file.getParent());
          Files.write(file, emptyNativeMethods(Files.readAllBytes(source)));
        }
      }
    }
    return target;
  }

  /**
   * Turns every {@code native void} method into an empty one and copies the rest unchanged. Works
   * on the class file directly, because bytecode libraries refuse class files of newer JDKs.
   */
  static byte[] emptyNativeMethods(byte[] classFile) throws IOException {
    DataInputStream in = new DataInputStream(new ByteArrayInputStream(classFile));
    ByteArrayOutputStream bytes = new ByteArrayOutputStream(classFile.length + 256);
    DataOutputStream out = new DataOutputStream(bytes);

    out.writeInt(in.readInt()); // magic
    out.writeInt(in.readInt()); // version
    int constants = in.readUnsignedShort();
    String[] strings = new String[constants];
    int codeName = 0;
    ByteArrayOutputStream poolBytes = new ByteArrayOutputStream();
    DataOutputStream pool = new DataOutputStream(poolBytes);
    for (int i = 1; i < constants; i++) {
      int tag = in.readUnsignedByte();
      pool.writeByte(tag);
      switch (tag) {
        case 1 -> { // Utf8
          strings[i] = in.readUTF();
          pool.writeUTF(strings[i]);
          codeName = "Code".equals(strings[i]) ? i : codeName;
        }
        case 3, 4, 9, 10, 11, 12, 17, 18 -> pool.write(in.readNBytes(4));
        case 5, 6 -> { // Long and Double take two entries
          pool.write(in.readNBytes(8));
          i++;
        }
        case 7, 8, 16, 19, 20 -> pool.write(in.readNBytes(2));
        case 15 -> pool.write(in.readNBytes(3));
        default -> throw new IOException("Unknown constant type " + tag);
      }
    }
    if (codeName == 0) {
      codeName = constants++;
      pool.writeByte(1);
      pool.writeUTF("Code");
    }
    out.writeShort(constants);
    out.write(poolBytes.toByteArray());

    out.write(in.readNBytes(6)); // access flags, this class, super class
    int interfaces = in.readUnsignedShort();
    out.writeShort(interfaces);
    out.write(in.readNBytes(2 * interfaces));

    int fields = in.readUnsignedShort();
    out.writeShort(fields);
    for (int i = 0; i < fields; i++) {
      out.write(in.readNBytes(6));
      copyAttributes(in, out, in.readUnsignedShort(), 0);
    }

    int methods = in.readUnsignedShort();
    out.writeShort(methods);
    for (int i = 0; i < methods; i++) {
      int access = in.readUnsignedShort();
      int name = in.readUnsignedShort();
      int descriptor = in.readUnsignedShort();
      int attributes = in.readUnsignedShort();
      boolean empty = (access & ACC_NATIVE) != 0 && strings[descriptor].endsWith(")V");
      out.writeShort(empty ? access & ~ACC_NATIVE : access);
      out.writeShort(name);
      out.writeShort(descriptor);
      copyAttributes(in, out, attributes, empty ? 1 : 0);
      if (empty) {
        out.writeShort(codeName);
        out.writeInt(13); // length of the rest
        out.writeShort(0); // stack
        out.writeShort(255); // locals, enough for any parameter list
        out.writeInt(1); // code length
        out.writeByte(0xb1); // return
        out.writeShort(0); // exception handlers
        out.writeShort(0); // attributes
      }
    }
    in.transferTo(out); // class attributes
    return bytes.toByteArray();
  }

  /** Copies the attributes of a field or method, the caller appends the additional ones. */
  private static void copyAttributes(DataInputStream in, DataOutputStream out, int count,
      int additional) throws IOException {
    out.writeShort(count + additional);
    for (int i = 0; i < count; i++) {
      out.writeShort(in.readUnsignedShort());
      int length = in.readInt();
      out.writeInt(length);
      out.write(in.readNBytes(length));
    }
  }

}
