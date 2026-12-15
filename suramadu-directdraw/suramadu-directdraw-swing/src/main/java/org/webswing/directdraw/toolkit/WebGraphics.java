package org.webswing.directdraw.toolkit;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.util.RenderUtil;
import org.webswing.directdraw.util.XorModeComposite;

import java.awt.*;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ImageObserver;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.WritableRaster;
import java.text.Bidi;
import java.util.Map;
import java.util.WeakHashMap;

public class WebGraphics extends AbstractVectorGraphics {

  WebImage thisImage;
  private DrawInstructionFactory dif;
  private boolean disposed;
  private int id;
  private boolean onDemandTexturePaint;
  private static Map<Image, ImageObserver> loadedImgs = new WeakHashMap<>();

  public WebGraphics(WebImage webImage) {
    super(new Dimension(webImage.getWidth(null), webImage.getHeight(null)));
    this.thisImage = webImage;
    this.dif = thisImage.getContext().getInstructionFactory();
    this.id = this.thisImage.getNextGraphicsId();
  }

  public WebGraphics(WebGraphics g) {
    super(g);
    this.thisImage = g.thisImage;
    this.dif = thisImage.getContext().getInstructionFactory();
    this.id = this.thisImage.getNextGraphicsId();
  }

  @Override
  public void draw(Shape s) {
    if (onDemandTexturePaint) {
      fillUnsupportedPaint(getStroke().createStrokedShape(s));
      return;
    }
    if (getStroke() instanceof BasicStroke) {
      if (thisImage.isFallbackActive()) {
        thisImage.addInstruction(this, dif.drawFallback(s));
      } else {
        thisImage.addInstruction(this, dif.draw(s, getClip()));
      }
    } else {
      fill(getStroke().createStrokedShape(s));
    }
  }

  @Override
  protected void changeClip(Shape clip) {
    super.changeClip(clip);
    if (thisImage.isFallbackActive()) {
      thisImage.addInstruction(this, dif.clipFallback(getClip()));
    }
  }

  /**
   * Rasterizes a shape filled with a Paint the client cannot reproduce (e.g. jsvg's MaskedPaint or
   * any other custom Paint) and sends it as an image. The PaintContext is sampled at the real
   * device coordinates, because such paints may depend on device space (masks, device-aligned
   * textures). Rendering the paint into a scratch image with its own device origin silently breaks
   * them.
   */
  private void fillUnsupportedPaint(Shape s) {
    AffineTransform tx = getTransform();
    Rectangle dev = tx.createTransformedShape(s).getBounds();
    Shape clip = getClip();
    if (clip != null) {
      dev = dev.intersection(tx.createTransformedShape(clip).getBounds());
    }
    if (dev.isEmpty()) {
      return;
    }
    AffineTransform imageTransform;
    try {
      imageTransform = tx.createInverse();
    } catch (NoninvertibleTransformException e) {
      return;
    }
    imageTransform.translate(dev.x, dev.y);

    BufferedImage img = new BufferedImage(dev.width, dev.height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = img.createGraphics();
    try {
      // 1. shape coverage in device space (antialiasing and clip honoured)
      g.setRenderingHints(getRenderingHints());
      g.translate(-dev.x, -dev.y);
      g.transform(tx);
      if (clip != null) {
        g.clip(clip);
      }
      g.setColor(Color.WHITE);
      g.fill(s);

      // 2. paint pixels at the real device coordinates, kept only where the shape covers
      PaintContext pc = getPaint().createContext(ColorModel.getRGBdefault(), dev, s.getBounds2D(),
          tx, getRenderingHints());
      try {
        Raster r = pc.getRaster(dev.x, dev.y, dev.width, dev.height);
        ColorModel cm = pc.getColorModel();
        WritableRaster wr = cm.createCompatibleWritableRaster(dev.width, dev.height);
        wr.setDataElements(0, 0, dev.width, dev.height,
            r.getDataElements(r.getMinX(), r.getMinY(), dev.width, dev.height, null));
        BufferedImage paintImg = new BufferedImage(cm, wr, cm.isAlphaPremultiplied(), null);
        g.setTransform(new AffineTransform());
        g.setClip(null);
        g.setComposite(AlphaComposite.SrcIn);
        g.drawImage(paintImg, 0, 0, null);
      } finally {
        pc.dispose();
      }
    } finally {
      g.dispose();
    }
    writeImage(img, imageTransform);
  }

  private BufferedImage toBufferedImage(RenderedImage image) {
    if (image instanceof BufferedImage bufferedImage) {
      return bufferedImage;
    }
    BufferedImage bufferedImage =
        new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = bufferedImage.createGraphics();
    graphics.drawRenderedImage(image, new AffineTransform());
    return bufferedImage;
  }

  protected boolean writeImage(Image image, AffineTransform transform, ImageObserver observer) {
    if (image instanceof WebImage || image instanceof VolatileWebImageWrapper) {
      WebImage wi =
          image instanceof WebImage wi1 ? wi1 : ((VolatileWebImageWrapper) image).getWebImage();
      if (wi.isDirty()) {
        thisImage.addInstruction(this,
            dif.drawWebImage(wi.extractReadOnlyWebImage(false), transform, null, null, getClip()));
      }
      return true;
    } else {
      ImageConvertResult result = toBufferedImage(image, observer);
      thisImage.addInstruction(this, dif.drawImage(result.image, transform, null, null, getClip()));
      return result.status;
    }
  }

  @Override
  public void fill(Shape s) {
    if (onDemandTexturePaint) {
      fillUnsupportedPaint(s);
      return;
    }
    thisImage.addInstruction(this, dif.fill(s, getClip()));
  }

  @Override
  protected void writeImage(RenderedImage image, AffineTransform transform) {
    thisImage.addInstruction(this,
        dif.drawImage(toBufferedImage(image), transform, null, null, getClip()));
  }

  @Override
  protected boolean writeImage(Image image, AffineTransform transform, Rectangle2D crop,
      Color bgcolor, ImageObserver observer) {
    if (crop != null && (crop.getWidth() <= 0 || crop.getHeight() <= 0)) {
      return true;
    }
    if (image instanceof WebImage || image instanceof VolatileWebImageWrapper) {
      WebImage wi =
          image instanceof WebImage wi1 ? wi1 : ((VolatileWebImageWrapper) image).getWebImage();
      if (wi.isDirty()) {
        thisImage.addInstruction(this, dif.drawWebImage(wi.extractReadOnlyWebImage(false),
            transform, crop, bgcolor, getClip()));
      }
      return true;
    } else {
      ImageConvertResult result = toBufferedImage(image, observer);
      thisImage.addInstruction(this,
          dif.drawImage(result.image, transform, crop, bgcolor, getClip()));
      return result.status;
    }
  }

  private ImageConvertResult toBufferedImage(Image image, ImageObserver observer) {
    if (image instanceof BufferedImage bufferedImage) {
      return new ImageConvertResult(true, bufferedImage);
    }

    boolean skip = loadedImgs.containsKey(image);
    if (!skip) {
      loadedImgs.put(image, RenderUtil.waitForImage(image));
    }

    int width = image.getWidth(observer);
    int height = image.getHeight(observer);
    BufferedImage bufferedImage = new BufferedImage(width <= 0 ? 1 : width,
        height <= 0 ? 1 : height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D graphics = bufferedImage.createGraphics();
    try {
      return new ImageConvertResult(graphics.drawImage(image, 0, 0, observer), bufferedImage);
    } finally {
      graphics.dispose();
    }
  }

  @Override
  protected void writeString(String string, double x, double y) {
    if (string.trim().length() == 0) {
      return;
    }
    Font font = getFont();
    if (Boolean.getBoolean(DirectDraw.DRAW_STRING_AS_PATH)
        || Bidi.requiresBidi(string.toCharArray(), 0, string.length())) {
      new TextLayout(string, font, getFontRenderContext()).draw(this, (int) x, (int) y);
    } else if (thisImage.getContext().requestFont(font)) {
      thisImage.addInstruction(this, dif.drawString(string, x, y, getClip(), getFontMetrics()));
    } else {
      thisImage.addInstruction(this,
          dif.drawGlyphList(string, font, x, y, getTransform(), getClip()));
    }
  }

  @Override
  protected void writeTransform(AffineTransform transform) {
    thisImage.addInstruction(this, dif.transform(transform));

  }

  @Override
  protected void writePaint(Paint paint) {
    try {
      this.onDemandTexturePaint = false;
      thisImage.addInstruction(this, dif.setPaint(paint));
    } catch (UnsupportedOperationException e) {
      this.onDemandTexturePaint = true;
    }
  }

  @Override
  public void writeStroke(Stroke stroke) {
    if (stroke instanceof BasicStroke basicStroke) {
      thisImage.addInstruction(this, dif.setStroke(basicStroke));
    }
  }

  @Override
  protected void writeComposite(Composite composite) {
    if (composite instanceof AlphaComposite ac) {
      thisImage.addInstruction(this, dif.setComposite(ac));
    } else if (composite instanceof XorModeComposite modeComposite) {
      thisImage.addInstruction(this, dif.setXorMode(modeComposite.getXorColor()));
    }
  }

  @Override
  protected void writeFont(Font font) {
    if (thisImage.getContext().requestFont(font)) {
      thisImage.addInstruction(this, dif.setFont(font));
    }
  }

  @Override
  public void copyArea(int x, int y, int width, int height, int dx, int dy) {
    Point2D abs = getTransform().transform(new Point(x, y), null);
    int absx = (int) abs.getX();
    int absy = (int) abs.getY();
    thisImage.addInstruction(this,
        dif.copyArea(absx + dx, absy + dy, width, height, dx, dy, getClip()));
  }

  @Override
  public Graphics create() {
    return new WebGraphics(this);
  }

  @Override
  public void setPaintMode() {
    setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER));
  }

  @Override
  public void setXORMode(Color c1) {
    setComposite(new XorModeComposite(c1));
  }

  @Override
  public GraphicsConfiguration getDeviceConfiguration() {
    return GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
        .getDefaultConfiguration();
  }

  public boolean isDisposed() {
    return disposed;
  }

  @Override
  public void dispose() {
    if (!disposed) {
      thisImage.addInstruction(this, dif.disposeGraphics(this));
      thisImage.dispose(this);
      disposed = true;
    }
  }

  public int getId() {
    return id;
  }

  private static class ImageConvertResult {

    public final boolean status;
    public final BufferedImage image;

    public ImageConvertResult(boolean status, BufferedImage image) {
      this.status = status;
      this.image = image;
    }
  }
}
