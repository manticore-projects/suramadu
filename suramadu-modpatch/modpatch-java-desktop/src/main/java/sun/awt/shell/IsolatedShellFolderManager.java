package sun.awt.shell;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Restricts every default {@link javax.swing.filechooser.FileSystemView} of the JVM to the Suramadu
 * transfer folder(s). Installed through the desktop property {@code Shell.shellFolderManager} when
 * {@code webswing.isolatedFs} is set.
 *
 * <p>
 * The JDK looks this class up with the bootstrap loader and silently falls back to the unrestricted
 * default unless it extends the package-private {@link ShellFolderManager}, hence it has to live in
 * this patched package.
 */
public class IsolatedShellFolderManager extends ShellFolderManager {

  private final File[] roots;

  public IsolatedShellFolderManager() {
    String path = System.getProperty("webswing.transfer.dir",
        System.getProperty("user.dir") + File.separator + "upload");
    String[] paths = path.split(File.pathSeparator);
    roots = new File[paths.length];
    for (int i = 0; i < paths.length; i++) {
      roots[i] = new File(paths[i]).getAbsoluteFile();
    }
  }

  @Override
  public Object get(String key) {
    return switch (key) {
      case "fileChooserDefaultFolder" -> existingRoots()[0];
      case "roots", "fileChooserComboBoxFolders", "fileChooserShortcutPanelFolders" ->
        existingRoots();
      default -> super.get(key);
    };
  }

  @Override
  public ShellFolder createShellFolder(File file) throws FileNotFoundException {
    if (!isInsideRoots(file)) {
      throw new FileNotFoundException("Path is outside the isolated file system: " + file);
    }
    return new IsolatedShellFolder(file, isFileSystemRoot(file));
  }

  @Override
  public boolean isFileSystemRoot(File file) {
    try {
      Path path = file.toPath().toRealPath();
      for (File root : roots) {
        if (path.equals(root.toPath().toRealPath())) {
          return true;
        }
      }
    } catch (IOException | RuntimeException e) {
      // not resolvable, so not one of the roots
    }
    return false;
  }

  private File[] existingRoots() {
    for (File root : roots) {
      root.mkdirs();
    }
    return roots.clone();
  }

  private boolean isInsideRoots(File file) {
    try {
      Path path = realPath(file.toPath().toAbsolutePath());
      for (File root : roots) {
        if (root.exists() && path.startsWith(root.toPath().toRealPath())) {
          return true;
        }
      }
    } catch (IOException | RuntimeException e) {
      // not resolvable, so not allowed
    }
    return false;
  }

  /** Same rules as org.webswing.toolkit.util.FileChooserIsolation, which is not visible here. */
  private static Path realPath(Path path) throws IOException {
    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
      return path.toRealPath();
    }
    Path name = path.getFileName();
    if (name == null || path.getParent() == null || name.toString().equals("..")) {
      throw new IOException("Unresolvable path " + path);
    }
    return realPath(path.getParent()).resolve(name).normalize();
  }

  private static final class IsolatedShellFolder extends DefaultShellFolder {
    private static final long serialVersionUID = 1L;
    private final boolean root;

    IsolatedShellFolder(File file, boolean root) {
      super(null, file);
      this.root = root;
    }

    @Override
    public File getParentFile() {
      return root ? null : super.getParentFile();
    }

    /** Rename within the same folder only, never as a move. */
    @Override
    public boolean renameTo(File target) {
      return target != null && getAbsoluteFile().getParentFile() != null
          && getAbsoluteFile().getParentFile().equals(target.getAbsoluteFile().getParentFile())
          && super.renameTo(target);
    }
  }
}
