package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;

import java.util.Arrays;

public class CombinedConst extends ImmutableDrawConstantHolder<int[]> {

  public CombinedConst(DirectDraw context, int... value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 19;
  }

  @Override
  public byte[] toMessage() {
    MessageWriter model = new MessageWriter();
    for (int i : value) {
      model.uint32(1, i);
    }
    return model.toByteArray();
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(value);
  }

  @Override
  public boolean equals(Object o) {
    return o == this || o instanceof CombinedConst cc && Arrays.equals(value, cc.value);
  }
}
