package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;

import java.util.Arrays;

public class PointsConst extends ImmutableDrawConstantHolder<int[]> {

  public PointsConst(DirectDraw context, int... value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 10;
  }

  @Override
  public byte[] toMessage() {
    MessageWriter model = new MessageWriter();
    for (int i : value) {
      model.sint32(1, i);
    }
    return model.toByteArray();
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(value);
  }

  @Override
  public boolean equals(Object o) {
    return o == this || o instanceof PointsConst pc && Arrays.equals(value, pc.value);
  }
}
