package org.webswing.ext.services;

import java.awt.Image;
import java.awt.ImageCapabilities;
import java.awt.image.VolatileImage;
import java.util.Collection;

public interface DirectDrawService {

  Image createImage(int width, int height);

  Image extractWebImage(Image webImage);

  byte[] buildWebImage(Image webImage);

  void resetCache();

  /** @param hashes fonts the browser already has, or null */
  void setCachedFonts(Collection<String> hashes);

  boolean isDirty(Image windowDecorationImage);

  VolatileImage createVolatileImage(int width, int height, ImageCapabilities caps,
      int transparency);

  void resetImage(Image webImage);

  void resetImageBeforeRepaint(Image webImage);
}
