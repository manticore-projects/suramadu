package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.geom.RoundRectangle2D;

public class RoundRectangleConst
    extends MutableDrawConstantHolder<RoundRectangle2D> {

  public RoundRectangleConst(DirectDraw context, RoundRectangle2D value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 13;
  }

  @Override
  protected byte[] buildMessage(RoundRectangle2D value) {
    return new MessageWriter().float32(1, (float) value.getX()).float32(2, (float) value.getY())
        .float32(3, (float) value.getWidth()).float32(4, (float) value.getHeight())
        .float32(5, (float) value.getArcWidth()).float32(6, (float) value.getArcHeight())
        .toByteArray();
  }

  @Override
  public RoundRectangle2D getValue() {
    float[] v = MessageReader.floats(message, 0, 0, 0, 0, 0, 0);
    return new RoundRectangle2D.Float(v[0], v[1], v[2], v[3], v[4], v[5]);
  }
}
