package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.geom.Ellipse2D;

public class EllipseConst extends MutableDrawConstantHolder<Ellipse2D> {

  public EllipseConst(DirectDraw context, Ellipse2D value) {
    super(context, value);
  }

  @Override
  protected byte[] buildMessage(Ellipse2D value) {
    return new MessageWriter().float32(1, (float) value.getX()).float32(2, (float) value.getY())
        .float32(3, (float) value.getWidth()).float32(4, (float) value.getHeight()).toByteArray();
  }

  @Override
  public int getFieldNumber() {
    return 12;
  }

  @Override
  public Ellipse2D getValue() {
    float[] v = MessageReader.floats(message, 0, 0, 0, 0);
    return new Ellipse2D.Float(v[0], v[1], v[2], v[3]);
  }
}
