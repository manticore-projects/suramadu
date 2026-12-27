package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;
import org.webswing.directdraw.util.XorModeComposite;

import java.awt.AlphaComposite;
import java.awt.Composite;

public class CompositeConst extends ImmutableDrawConstantHolder<Composite> {

  private static final int XOR_MODE = 13;

  public CompositeConst(DirectDraw context, Composite value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 16;
  }

  @Override
  public byte[] toMessage() {
    MessageWriter model = new MessageWriter();
    if (value instanceof AlphaComposite avalue) {
      model.uint32(1, avalue.getRule()); // the numbers are those of AlphaComposite
      if (avalue.getAlpha() != 1f) {
        model.float32(2, avalue.getAlpha());
      }
    } else if (value instanceof XorModeComposite composite) {
      model.uint32(1, XOR_MODE);
      model.fixed32(3, ColorConst.toRGBA(composite.getXorColor()));
    }
    return model.toByteArray();
  }
}
