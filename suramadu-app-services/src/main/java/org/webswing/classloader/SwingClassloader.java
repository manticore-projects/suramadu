package org.webswing.classloader;

import org.webswing.util.AppLogger;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandler;
import java.security.AllPermission;
import java.security.CodeSource;
import java.security.Permissions;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;

public class SwingClassloader extends URLClassLoader {

  /** Calls to redirect in the classes of the application, see {@link #modifyClass}. */
  private static final Map<ClassFilePatcher.MethodName, ClassFilePatcher.MethodName> REDIRECTIONS =
      new HashMap<>();
  private static URLStreamHandler originalJarHandler;

  static {
    redirect("java.lang.ClassLoader getSystemClassLoader ()Ljava/lang/ClassLoader;",
        "org.webswing.special.RedirectedMethods getSystemClassLoader ()Ljava/lang/ClassLoader;");
    redirect("java.lang.ClassLoader getPlatformClassLoader ()Ljava/lang/ClassLoader;",
        "org.webswing.special.RedirectedMethods getPlatformClassLoader ()Ljava/lang/ClassLoader;");
    redirect(
        "com.intellij.openapi.util.ClassLoaderUtil getPlatformLoaderParentIfOnJdk9 ()Ljava/lang/ClassLoader;",
        "org.webswing.special.RedirectedMethods getPlatformLoaderParentIfOnJdk9 ()Ljava/lang/ClassLoader;");
    redirect("java.lang.ClassLoader getSystemResource (Ljava/lang/String;)Ljava/net/URL;",
        "org.webswing.special.RedirectedMethods getSystemResource (Ljava/lang/String;)Ljava/net/URL;");
    redirect(
        "java.lang.ClassLoader getSystemResourceAsStream (Ljava/lang/String;)Ljava/io/InputStream;",
        "org.webswing.special.RedirectedMethods getSystemResourceAsStream (Ljava/lang/String;)Ljava/io/InputStream;");
    redirect("java.lang.ClassLoader getSystemResources (Ljava/lang/String;)Ljava/util/Enumeration;",
        "org.webswing.special.RedirectedMethods getSystemResources (Ljava/lang/String;)Ljava/util/Enumeration;");
    if (!Boolean.getBoolean(org.webswing.Constants.SWING_START_SYS_ALLOW_REDIRECT_STD_OUT)) {
      redirect("java.lang.System setErr (Ljava/io/PrintStream;)V",
          "org.webswing.special.RedirectedMethods setErr (Ljava/io/PrintStream;)V");
      redirect("java.lang.System setOut (Ljava/io/PrintStream;)V",
          "org.webswing.special.RedirectedMethods setOut (Ljava/io/PrintStream;)V");
    }
    redirect(
        "netscape.javascript.JSObject getWindow (Ljava/applet/Applet;)Lnetscape/javascript/JSObject;",
        "org.webswing.toolkit.jslink.WebJSObject getWindow (Ljava/applet/Applet;)Lnetscape/javascript/JSObject;");
    // ignore outline drag mode for JDesktopPane
    redirect("javax.swing.JDesktopPane putClientProperty (Ljava/lang/Object;Ljava/lang/Object;)V",
        "org.webswing.special.RedirectedMethods putClientProperty (Ljavax/swing/JDesktopPane;Ljava/lang/Object;Ljava/lang/Object;)V");

    if ("true".equalsIgnoreCase(
        System.getProperty(org.webswing.Constants.SWING_START_SYS_PROP_ISOLATED_FS, ""))) {
      redirect("java.io.File listRoots ()[Ljava/io/File;",
          "org.webswing.special.RedirectedMethods listRoots ()[Ljava/io/File;");
    }
    // printing methods
    // PrintService[] javax.print.PrintServiceLookup.lookupPrintServices(DocFlavor flavor,
    // AttributeSet attributes)
    redirect(
        "javax.print.PrintServiceLookup lookupPrintServices (Ljavax/print/DocFlavor;Ljavax/print/attribute/AttributeSet;)[Ljavax/print/PrintService;",
        "org.webswing.special.RedirectedMethods lookupPrintServices (Ljavax/print/DocFlavor;Ljavax/print/attribute/AttributeSet;)[Ljavax/print/PrintService;");

    try {
      List<Field> candidates = new ArrayList<Field>();
      for (Field f : URL.class.getDeclaredFields()) {
        if (f.getType() == URLStreamHandler.class) {
          candidates.add(f);
        }
      }
      Field f = candidates.get(0);
      f.setAccessible(true);
      originalJarHandler = (URLStreamHandler) f.get(new URL("jar:file:/sample.jar!/"));
    } catch (Throwable t) {
      AppLogger.error("Unable to resolve the original URL stream handler:", t);
    }
  }

  private static void redirect(String method, String replacement) {
    REDIRECTIONS.put(ClassFilePatcher.MethodName.parse(method),
        ClassFilePatcher.MethodName.parse(replacement));
  }

  private Hashtable<String, Class<?>> classes = new Hashtable<String, Class<?>>(); // Hashtable is
  // synchronized
  // thus
  // thread-safe
  private String[] ignoredPackages;
  private ClassModificationRegister modRegister = new ClassModificationRegister();
  private final FallbackURLClassLoader repoClassLoader;

  public SwingClassloader(URL[] classpath, ClassLoader parent) {
    super(new URL[] {}, parent);
    this.ignoredPackages = new String[] {"org.webswing.special.", "org.webswing.model.",
        "org.webswing.toolkit.", "netscape.javascript."};
    this.repoClassLoader = new FallbackURLClassLoader(classpath);
  }

  protected synchronized Class<?> loadClass(String class_name, boolean resolve)
      throws ClassNotFoundException {
    Class<?> cl = null;
    /*
     * First try: lookup hash table.
     */
    if ((cl = classes.get(class_name)) == null) {
      /*
       * Second try: Load system class using system class loader. You better don't mess around with them.
       */
      try {
        cl = getSystemClassLoader().loadClass(class_name);
      } catch (ClassNotFoundException e) {
        // not found in system classloader
      }
      /*
       * Third try: Load ignored packages outside SwingClassloader
       */
      if (cl == null) {
        for (int i = 0; i < ignoredPackages.length; i++) {
          if (class_name.startsWith(ignoredPackages[i])) {
            cl = getParent().loadClass(class_name);
            break;
          }
        }
      }
      if (cl == null) {
        /*
         * Fourth try: Special request?
         */

        cl = findClass(class_name);

      }
      if (resolve) {
        resolveClass(cl);
      }
    }
    classes.put(class_name, cl);
    return cl;
  }

  @Override
  protected void addURL(URL url) {
    try {
      java.lang.reflect.Method m =
          repoClassLoader.getClass().getSuperclass().getDeclaredMethod("addURL", URL.class);
      m.setAccessible(true);
      m.invoke(repoClassLoader, url);
    } catch (Exception e) {
      AppLogger.error("Failed to addURL to SwingClassloader", e);
    }
  }

  protected void addAppURL(URL url) {
    addURL(url);
  }

  /**
   * Redirects calls which would leave the sandbox of the application (system class loader, standard
   * output, printers ..) to our own implementation.
   */
  private byte[] modifyClass(String className, byte[] original) {
    byte[] modified;
    try {
      modified = new ClassFilePatcher(original).redirect(REDIRECTIONS);
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      // damaged or protected class file: leave the decision to the JVM
      AppLogger.warn("Class " + className + " is not modified", e);
      return original;
    }
    modRegister.setModificationState(className, modified != null);
    return modified == null ? original : modified;
  }

  private void definePackage(String pkgname) {
    Package s = getPackage(pkgname);
    if (s == null) {
      super.definePackage(pkgname, null, null, null, null, null, null, null);
    }
  }

  @Override
  public InputStream getResourceAsStream(String name) {
    InputStream result = repoClassLoader.getResourceAsStream(name);
    if (result == null) {
      result = getParent().getResourceAsStream(name);
    }
    return result;
  }

  @Override
  public URL getResource(String name) {
    return repoClassLoader.getResource(name);
  }

  @Override
  public Enumeration<URL> getResources(String name) throws IOException {
    return repoClassLoader.getResources(name);
  }

  @Override
  protected Class<?> findClass(String class_name) throws ClassNotFoundException {
    byte[] bytes;
    // Fifth try: Load classes from the class path of the application
    try {
      bytes = loadClassBytes(class_name);
      String packageName = class_name.substring(0, Math.max(class_name.lastIndexOf('.'), 0));
      // do not modify our own classes
      boolean own = packageName.startsWith("org.webswing");
      if (!own && !packageName.isEmpty()) {
        definePackage(packageName);
      }
      if (!own && !modRegister.canSkipModification(class_name)) {
        bytes = modifyClass(class_name, bytes);
      }
      modRegister.notifyClassLoaded(class_name);
    } catch (ClassNotFoundException e) {
      // in case the class was loaded from external source using defineClass (ie. remote EJB stub)
      Class<?> cl = findLoadedClass(class_name);
      if (cl != null) {
        return cl;
      } else {
        throw new ClassNotFoundException(class_name);
      }
    }
    Permissions perms = new Permissions();
    perms.add(new AllPermission());
    String classFilePath =
        repoClassLoader.getResource(class_name.replace('.', '/') + ".class").toExternalForm();
    int jarSeparatorIndex = classFilePath.lastIndexOf('!');
    boolean inJar = classFilePath.startsWith("jar:");
    classFilePath = jarSeparatorIndex > 0 && inJar ? classFilePath.substring(4, jarSeparatorIndex)
        : classFilePath;
    CodeSource source = null;
    try {
      source = new CodeSource(new URL(classFilePath), new Certificate[] {});
    } catch (MalformedURLException e) {
      AppLogger.fatal("Exception resolving code source:", e);
      // should not happen
    }
    ProtectionDomain allPermDomain = new ProtectionDomain(source, perms);
    return defineClassWithLvttFix(class_name, bytes, allPermDomain);
  }

  public byte[] loadClassBytes(String className) throws ClassNotFoundException {
    String classFile = className.replace('.', '/');
    try (InputStream is = repoClassLoader.getResourceAsStream(classFile + ".class")) {
      if (is == null) {
        throw new ClassNotFoundException(className + " not found.");
      }
      return is.readAllBytes();
    } catch (IOException e) {
      throw new ClassNotFoundException(className + " not found: " + e, e);
    }
  }

  /**
   * Defines a class from raw bytes, with a targeted workaround for JDK 25's stricter
   * {@code LocalVariableTypeTable} (LVTT) validation.
   *
   * <p>
   * JDK 25 rejects {@code Code} attributes that contain either:
   * <ul>
   * <li>more than one {@code LocalVariableTypeTable} attribute per method, or</li>
   * <li>duplicate entries (same name + slot) within a single table.</li>
   * </ul>
   * Both cases violate the JVM spec §4.7.14 as interpreted by JDK 25, but were silently accepted by
   * earlier JDKs and masked by {@code -noverify}. The LVTT attribute is debug-only and has no
   * runtime effect, so removing it is safe.
   *
   * <p>
   * When a {@link ClassFormatError} citing {@code LocalVariableTypeTable} is caught, all LVTT
   * attributes are removed and {@code defineClass} is retried.
   *
   * @see <a href="https://github.com/qos-ch/slf4j/issues/483">slf4j#483</a>
   */
  private Class<?> defineClassWithLvttFix(String className, byte[] bytes, ProtectionDomain domain) {
    try {
      return defineClass(className, bytes, 0, bytes.length, domain);
    } catch (ClassFormatError e) {
      if (e.getMessage() != null && e.getMessage().contains("LocalVariableTypeTable")) {
        AppLogger.debug(className + " has duplicate LocalVariableTypeTable, try without", e);
        byte[] fixed = removeLocalVariableTypeTables(className, bytes);
        return defineClass(className, fixed, 0, fixed.length, domain);
      }
      throw e;
    }
  }

  private static byte[] removeLocalVariableTypeTables(String className, byte[] bytes) {
    try {
      return new ClassFilePatcher(bytes).removeLocalVariableTypeTables();
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      AppLogger.warn("Failed removing LocalVariableTypeTable from " + className, e);
      return bytes; // fall through; defineClass will throw the original error again
    }
  }

  public static boolean isModified(Class<?> c) throws IOException {
    String classFile = c.getName().replace('.', '/') + ".class";
    try (InputStream is = c.getClassLoader().getResourceAsStream(classFile)) {
      return new ClassFilePatcher(is.readAllBytes()).redirect(REDIRECTIONS) != null;
    }
  }

  private static class FallbackURLClassLoader extends URLClassLoader {

    public FallbackURLClassLoader(URL[] urls) {
      super(urls);
    }

    @Override
    public URL findResource(String name) {
      // This is to prevent ClassCircularityError caused by custom jar URLStreamHandler (ie. in
      // netbeans platform apps)
      URL unsafe = super.findResource(name);
      if (originalJarHandler != null && unsafe != null && unsafe.getProtocol().startsWith("jar")) {
        try {
          URL safeurl = new URL(null, unsafe.toString(), originalJarHandler);
          return safeurl;
        } catch (MalformedURLException e) {
          AppLogger.error("Converting " + unsafe.toString() + " to safe url failed", e);
        }
      }
      return unsafe;
    }
  }
}
