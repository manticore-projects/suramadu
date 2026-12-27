package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.geom.Rectangle2D;

public class RectangleConst extends MutableDrawConstantHolder<Rectangle2D> {

  public RectangleConst(DirectDraw context, Rectangle2D value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 11;
  }

  @Override
  protected byte[] buildMessage(Rectangle2D value) {
    return new MessageWriter().float32(1, (float) value.getX()).float32(2, (float) value.getY())
        .float32(3, (float) value.getWidth()).float32(4, (float) value.getHeight()).toByteArray();
  }

  @Override
  public Rectangle2D getValue() {
    return getValue(message);
  }

  static Rectangle2D getValue(byte[] message) {
    float[] v = MessageReader.floats(message, 0, 0, 0, 0);
    return new Rectangle2D.Float(v[0], v[1], v[2], v[3]);
  }
}
