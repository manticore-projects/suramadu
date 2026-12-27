package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;
import org.webswing.directdraw.util.DirectDrawUtils;

import java.awt.Color;
import java.awt.RadialGradientPaint;
import java.util.Arrays;

public class RadialGradientConst extends ImmutableDrawConstantHolder<RadialGradientPaint> {

  public RadialGradientConst(DirectDraw context, RadialGradientPaint value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 9;
  }

  @Override
  public byte[] toMessage() {
    MessageWriter model = new MessageWriter(64);
    model.sint32(1, (int) value.getCenterPoint().getX());
    model.sint32(2, (int) value.getCenterPoint().getY());
    model.sint32(3, (int) value.getFocusPoint().getX());
    model.sint32(4, (int) value.getFocusPoint().getY());
    model.sint32(5, (int) value.getRadius());
    for (Color color : value.getColors()) {
      model.fixed32(6, ColorConst.toRGBA(color));
    }
    for (float fraction : value.getFractions()) {
      model.float32(7, fraction);
    }
    model.uint32(8, value.getCycleMethod().ordinal()); // same order as CyclicMethodProto
    return model.toByteArray();
  }

  @Override
  public int hashCode() {
    int result = 1;
    result = 31 * result + value.getCenterPoint().hashCode();
    result = 31 * result + value.getFocusPoint().hashCode();
    result = 31 * result + DirectDrawUtils.hashCode(value.getRadius());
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
    if (!(o instanceof RadialGradientConst)) {
      return false;
    }
    RadialGradientConst other = (RadialGradientConst) o;
    return value.getCenterPoint().equals(other.value.getCenterPoint())
        && value.getFocusPoint().equals(other.value.getFocusPoint())
        && Float.floatToIntBits(value.getRadius()) == Float.floatToIntBits(other.value.getRadius())
        && Arrays.equals(value.getColors(), other.value.getColors())
        && Arrays.equals(value.getFractions(), other.value.getFractions())
        && value.getCycleMethod() == other.value.getCycleMethod();
  }
}
