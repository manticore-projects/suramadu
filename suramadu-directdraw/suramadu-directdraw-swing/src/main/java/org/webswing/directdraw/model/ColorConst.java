package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.Color;

public class ColorConst extends ImmutableDrawConstantHolder<Color> {

  public ColorConst(DirectDraw context, Color value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 2;
  }

  @Override
  public byte[] toMessage() {
    return new MessageWriter(5).fixed32(1, toRGBA(value)).toByteArray();
  }

  public static int toRGBA(Color color) {
    return (color.getRGB() << 8) | color.getAlpha();
  }
}
