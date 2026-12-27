package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.geom.AffineTransform;

public class TransformConst extends MutableDrawConstantHolder<AffineTransform> {

  public TransformConst(DirectDraw context, AffineTransform value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 4;
  }

  @Override
  protected byte[] buildMessage(AffineTransform value) {
    MessageWriter model = new MessageWriter();
    if (value.getScaleX() != 1) {
      model.float32(1, (float) value.getScaleX());
    }
    if (value.getShearY() != 0) {
      model.float32(2, (float) value.getShearY());
    }
    if (value.getShearX() != 0) {
      model.float32(3, (float) value.getShearX());
    }
    if (value.getScaleY() != 1) {
      model.float32(4, (float) value.getScaleY());
    }
    if (value.getTranslateX() != 0) {
      model.float32(5, (float) value.getTranslateX());
    }
    if (value.getTranslateY() != 0) {
      model.float32(6, (float) value.getTranslateY());
    }
    return model.toByteArray();
  }

  @Override
  public AffineTransform getValue() {
    float[] m = MessageReader.floats(message, 1, 0, 0, 1, 0, 0);
    return new AffineTransform(m[0], m[1], m[2], m[3], m[4], m[5]);
  }
}
