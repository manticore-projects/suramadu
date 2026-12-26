package org.webswing.server.common.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

public final class FileUtil {

  private FileUtil() {}

  /** Writes a stream to a file, creates missing folders, and closes the stream. */
  public static void copyToFile(InputStream in, File file) throws IOException {
    try (in; var out = Files.newOutputStream(createParent(file))) {
      in.transferTo(out);
    }
  }

  public static Path createParent(File file) throws IOException {
    File parent = file.getParentFile();
    if (parent != null && !parent.isDirectory()) {
      Files.createDirectories(parent.toPath());
    }
    return file.toPath();
  }

  /** Deletes a folder with its content. Links are removed, their targets are not touched. */
  public static void deleteDirectory(File directory) throws IOException {
    Path root = directory.toPath();
    if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    Files.walkFileTree(root, new SimpleFileVisitor<>() {
      @Override
      public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
        Files.delete(file);
        return FileVisitResult.CONTINUE;
      }

      @Override
      public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
        if (e != null) {
          throw e;
        }
        Files.delete(dir);
        return FileVisitResult.CONTINUE;
      }
    });
  }
}
