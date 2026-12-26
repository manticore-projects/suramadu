package org.webswing.toolkit.util;

import org.webswing.Constants;
import org.webswing.util.AppLogger;

import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileFilter;
import javax.swing.filechooser.FileSystemView;

/**
 * Decides which part of the server file system a {@link JFileChooser} may use.
 *
 * <ul>
 * <li>client property {@code webswingFileDialogSandbox}: that directory and everything below</li>
 * <li>otherwise with {@code webswing.isolatedFs}: the transfer folder(s)</li>
 * <li>otherwise: unrestricted, the chooser is not touched at all</li>
 * </ul>
 *
 * This restricts file dialogs only. It does not limit what the application does with java.io.
 */
public final class FileChooserIsolation {

  private static final String NO_PLACES_BAR = "FileChooser.noPlacesBar";
  private static final String LISTENER_INSTALLED = "webswing.isolationListener";
  private static final List<File> TRANSFER_ROOTS = new ArrayList<>();

  static {
    String path = System.getProperty(Constants.SWING_START_SYS_PROP_TRANSFER_DIR,
        System.getProperty("user.dir") + "/upload");
    for (String p : path.split(File.pathSeparator)) {
      TRANSFER_ROOTS.add(new File(p).getAbsoluteFile());
    }
    if (isIsolatedFs()) {
      TRANSFER_ROOTS.forEach(File::mkdirs);
      if (Boolean.getBoolean(Constants.SWING_START_SYS_PROP_USE_SHARED_USER_HOME)) {
        System.setProperty("user.home", TRANSFER_ROOTS.get(0).getPath());
      }
    }
  }

  private FileChooserIsolation() {}

  private static boolean isIsolatedFs() {
    return Boolean.getBoolean(Constants.SWING_START_SYS_PROP_ISOLATED_FS);
  }

  public static boolean hasSandbox(JFileChooser chooser) {
    return chooser.getClientProperty(Constants.FILE_CHOOSER_PROP_DIALOG_SANDBOX) != null
        && !Constants.FILE_CHOOSER_DIALOG_MODE_LOCAL
            .equals(chooser.getClientProperty(Constants.FILE_CHOOSER_PROP_DIALOG_MODE));
  }

  /**
   * Allowed directories: {@code null} means unrestricted, an empty list means nothing is allowed
   * (sandbox requested, but not usable).
   */
  private static List<File> allowedRoots(JFileChooser chooser) {
    if (hasSandbox(chooser)) {
      Object value = chooser.getClientProperty(Constants.FILE_CHOOSER_PROP_DIALOG_SANDBOX);
      File dir = value instanceof File f ? f : new File(value.toString());
      return dir.isAbsolute() && dir.isDirectory() ? List.of(dir) : List.of();
    }
    return isIsolatedFs() ? TRANSFER_ROOTS : null;
  }

  public static boolean isAllowed(JFileChooser chooser, File file) {
    List<File> roots = allowedRoots(chooser);
    return roots == null || file != null && roots.stream().anyMatch(r -> isInside(r, file));
  }

  /** True for the directory itself and everything below it, after resolving symbolic links. */
  static boolean isInside(File root, File file) {
    try {
      return realPath(file.toPath().toAbsolutePath()).startsWith(root.toPath().toRealPath());
    } catch (IOException | RuntimeException e) {
      return false; // not resolvable (dangling link, invalid name, no access): never allowed
    }
  }

  private static Path realPath(Path path) throws IOException {
    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
      return path.toRealPath();
    }
    // a file to be created does not exist yet: resolve the closest existing parent instead
    Path name = path.getFileName();
    if (name == null || path.getParent() == null || name.toString().equals("..")) {
      throw new IOException("Unresolvable path " + path);
    }
    return realPath(path.getParent()).resolve(name).normalize();
  }

  /**
   * Applies the restriction to a chooser that is about to be used. Has to run on the EDT.
   *
   * @return false if the requested sandbox is not usable and the dialog must not be shown
   */
  public static boolean prepare(JFileChooser chooser) {
    List<File> roots = allowedRoots(chooser);
    FileSystemView view = chooser.getFileSystemView();
    if (hasSandbox(chooser)) {
      if (roots.isEmpty()) {
        AppLogger.error("File dialog refused, sandbox is not an absolute existing directory: "
            + chooser.getClientProperty(Constants.FILE_CHOOSER_PROP_DIALOG_SANDBOX));
        return false;
      }
      if (!(view instanceof SandboxFileSystemView s && s.root.equals(roots.get(0)))) {
        FileSystemView original = view instanceof SandboxFileSystemView s ? s.original : view;
        installView(chooser, new SandboxFileSystemView(roots.get(0), original));
      }
    } else if (view instanceof SandboxFileSystemView s) {
      installView(chooser, s.original); // chooser is reused without the sandbox
    }
    if (roots != null) {
      if (chooser.getClientProperty(LISTENER_INSTALLED) == null) {
        chooser.putClientProperty(LISTENER_INSTALLED, true);
        chooser.addPropertyChangeListener(JFileChooser.DIRECTORY_CHANGED_PROPERTY,
            e -> keepInside(chooser, (File) e.getOldValue()));
      }
      keepInside(chooser, null);
    }
    return true;
  }

  private static void keepInside(JFileChooser chooser, File previous) {
    if (!isAllowed(chooser, chooser.getCurrentDirectory())) {
      List<File> roots = allowedRoots(chooser);
      if (!roots.isEmpty()) {
        chooser.setCurrentDirectory(
            previous != null && isAllowed(chooser, previous) ? previous : roots.get(0));
      }
    }
  }

  /** The look and feel caches the view when it builds the chooser, so the UI is created again. */
  private static void installView(JFileChooser chooser, FileSystemView view) {
    FileFilter filter = chooser.getFileFilter();
    File selected = chooser.getSelectedFile();
    File[] selectedFiles = chooser.getSelectedFiles();
    JRootPane rootPane = SwingUtilities.getRootPane(chooser);
    Component focus = rootPane == null ? null : rootPane.getDefaultButton();
    boolean defaultButton = focus != null && SwingUtilities.isDescendingFrom(focus, chooser);

    chooser.setFileSystemView(view);
    if (view instanceof SandboxFileSystemView) {
      updateUIWithoutShortcuts(chooser);
    } else {
      chooser.updateUI();
    }

    chooser.setFileFilter(filter);
    if (chooser.isMultiSelectionEnabled() && selectedFiles.length > 0) {
      chooser.setSelectedFiles(null);
      chooser.setSelectedFiles(selectedFiles);
    } else if (selected != null) {
      chooser.setSelectedFile(null);
      chooser.setSelectedFile(selected);
    }
    if (defaultButton) {
      JButton button = chooser.getUI().getDefaultButton(chooser);
      rootPane.setDefaultButton(button);
    }
    chooser.revalidate();
    chooser.repaint();
  }

  /**
   * The shortcut panel lists JVM-wide folders (the transfer folder), which are out of reach in a
   * sandbox. Look and feels read this setting only while they build the chooser.
   */
  private static void updateUIWithoutShortcuts(JFileChooser chooser) {
    Object previous = UIManager.get(NO_PLACES_BAR);
    UIManager.put(NO_PLACES_BAR, true);
    try {
      chooser.updateUI();
    } finally {
      UIManager.put(NO_PLACES_BAR, null); // back to the look and feel's own value
      if (!Objects.equals(previous, UIManager.get(NO_PLACES_BAR))) {
        UIManager.put(NO_PLACES_BAR, previous); // it was set by the application
      }
    }
  }

  /** File system that starts at one directory: navigation goes down, but never above it. */
  private static final class SandboxFileSystemView extends FileSystemView {
    private final File root;
    private final FileSystemView original;

    SandboxFileSystemView(File root, FileSystemView original) {
      this.root = root;
      this.original = original;
    }

    private boolean isRootDir(File f) {
      return isInside(root, f) && isInside(f, root);
    }

    @Override
    public File[] getRoots() {
      return new File[] {root};
    }

    @Override
    public File getHomeDirectory() {
      return root;
    }

    @Override
    public File getDefaultDirectory() {
      return root;
    }

    @Override
    public boolean isRoot(File f) {
      return f != null && isRootDir(f);
    }

    @Override
    public boolean isFileSystemRoot(File dir) {
      return isRoot(dir);
    }

    @Override
    public File getParentDirectory(File dir) {
      if (dir == null || isRootDir(dir)) {
        return null;
      }
      File parent = dir.getAbsoluteFile().getParentFile();
      return parent != null && isInside(root, parent) ? parent : root;
    }

    @Override
    public File[] getFiles(File dir, boolean useFileHiding) {
      File[] files = isInside(root, dir) ? dir.listFiles() : null;
      if (files == null) {
        return new File[0];
      }
      List<File> visible = new ArrayList<>();
      for (File f : files) {
        if ((!useFileHiding || !isHiddenFile(f)) && isInside(root, f)) {
          visible.add(f);
        }
      }
      return visible.toArray(new File[0]);
    }

    @Override
    public File createNewFolder(File dir) throws IOException {
      if (!isInside(root, dir)) {
        throw new IOException("Folder is outside the sandbox: " + dir);
      }
      String base = UIManager.getString("FileChooser.other.newFolder");
      base = base == null ? "NewFolder" : base;
      File folder = new File(dir, base);
      for (int i = 1; folder.exists(); i++) {
        folder = new File(dir, base + "." + i);
      }
      if (!folder.mkdir()) {
        throw new IOException("Could not create folder " + folder);
      }
      return folder;
    }

    // the defaults below ask the JVM-wide shell folder manager, which knows no sandbox

    @Override
    public File[] getChooserComboBoxFiles() {
      return getRoots();
    }

    @Override
    public String getSystemDisplayName(File f) {
      return f == null ? null : f.getName().isEmpty() ? f.getPath() : f.getName();
    }

    @Override
    public String getSystemTypeDescription(File f) {
      return null;
    }

    @Override
    public Icon getSystemIcon(File f) {
      return f == null ? null
          : UIManager.getIcon(f.isDirectory() ? "FileView.directoryIcon" : "FileView.fileIcon");
    }

    @Override
    public boolean isFileSystem(File f) {
      return true;
    }

    @Override
    public boolean isParent(File folder, File file) {
      return folder != null && file != null
          && folder.getAbsoluteFile().equals(file.getAbsoluteFile().getParentFile());
    }
  }
}
