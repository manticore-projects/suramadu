package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.Color;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint.CycleMethod;
import java.awt.geom.Point2D;
import java.util.Arrays;

public class LinearGradientConst extends ImmutableDrawConstantHolder<LinearGradientPaint> {

  public LinearGradientConst(DirectDraw context, LinearGradientPaint value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 8;
  }

  @Override
  public byte[] toMessage() {
    return toMessage(value.getStartPoint(), value.getEndPoint(), value.getColors(),
        value.getFractions(), value.getCycleMethod());
  }

  static byte[] toMessage(Point2D start, Point2D end, Color[] colors, float[] fractions,
      CycleMethod repeat) {
    MessageWriter model = new MessageWriter(64);
    model.sint32(1, (int) start.getX()).sint32(2, (int) start.getY());
    model.sint32(3, (int) end.getX()).sint32(4, (int) end.getY());
    for (Color color : colors) {
      model.fixed32(5, ColorConst.toRGBA(color));
    }
    for (float fraction : fractions) {
      model.float32(6, fraction);
    }
    return model.uint32(7, repeat.ordinal()).toByteArray(); // same order as CyclicMethodProto
  }

  @Override
  public int hashCode() {
    int result = 1;
    result = 31 * result + value.getStartPoint().hashCode();
    result = 31 * result + value.getEndPoint().hashCode();
    result = 31 * result + Arrays.hashCode(value.getColors());
    result = 31 * result + Arrays.hashCode(value.getFractions());
    result = 31 * result + value.getCycleMethod().hashCode();
    return result;
  }

  @Override
  public boolean equals(Object o) {
    if (o == this) {
      return true;
    }
    if (!(o instanceof LinearGradientConst)) {
      return false;
    }
    LinearGradientConst other = (LinearGradientConst) o;
    return value.getStartPoint().equals(other.value.getStartPoint())
        && value.getEndPoint().equals(other.value.getEndPoint())
        && Arrays.equals(value.getColors(), other.value.getColors())
        && Arrays.equals(value.getFractions(), other.value.getFractions())
        && value.getCycleMethod() == other.value.getCycleMethod();
  }
}
