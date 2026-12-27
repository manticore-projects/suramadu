package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.geom.Arc2D;

public class ArcConst extends MutableDrawConstantHolder<Arc2D> {

  private static final int ARC_TYPE = 7;

  public ArcConst(DirectDraw context, Arc2D value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 14;
  }

  @Override
  protected byte[] buildMessage(Arc2D value) {
    return new MessageWriter().float32(1, (float) value.getX()).float32(2, (float) value.getY())
        .float32(3, (float) value.getWidth()).float32(4, (float) value.getHeight())
        .float32(5, (float) value.getAngleStart()).float32(6, (float) value.getAngleExtent())
        .uint32(ARC_TYPE, value.getArcType()).toByteArray();
  }

  @Override
  public Arc2D getValue() {
    float[] v = new float[6];
    int type = Arc2D.OPEN;
    MessageReader in = new MessageReader(message);
    while (in.next()) {
      if (in.field() == ARC_TYPE) {
        type = in.varint();
      } else {
        v[in.field() - 1] = in.float32();
      }
    }
    return new Arc2D.Float(v[0], v[1], v[2], v[3], v[4], v[5], type);
  }
}
