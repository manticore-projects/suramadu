package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.BasicStroke;

public class StrokeConst extends ImmutableDrawConstantHolder<BasicStroke> {

  public StrokeConst(DirectDraw context, BasicStroke value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 15;
  }

  @Override
  public byte[] toMessage() {
    // the numbers for join and cap are those of BasicStroke
    MessageWriter model =
        new MessageWriter().float32(1, value.getLineWidth()).float32(2, value.getMiterLimit())
            .uint32(3, value.getLineJoin()).uint32(4, value.getEndCap());
    if (value.getDashArray() != null) {
      for (float d : value.getDashArray()) {
        model.float32(5, d);
      }
    }
    return model.float32(6, value.getDashPhase()).toByteArray();
  }
}
