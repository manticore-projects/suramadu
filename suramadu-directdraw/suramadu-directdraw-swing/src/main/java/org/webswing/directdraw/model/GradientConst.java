package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.util.DirectDrawUtils;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.MultipleGradientPaint.CycleMethod;

public class GradientConst extends ImmutableDrawConstantHolder<GradientPaint> {

  public GradientConst(DirectDraw context, GradientPaint value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 8;
  }

  @Override
  public byte[] toMessage() {
    return LinearGradientConst.toMessage(value.getPoint1(), value.getPoint2(),
        new Color[] {value.getColor1(), value.getColor2()}, new float[] {0f, 1f},
        value.isCyclic() ? CycleMethod.REPEAT : CycleMethod.NO_CYCLE);
  }

  @Override
  public int hashCode() {
    int result = 1;
    result = 31 * result + value.getPoint1().hashCode();
    result = 31 * result + value.getPoint2().hashCode();
    result = 31 * result + value.getColor1().hashCode();
    result = 31 * result + value.getColor2().hashCode();
    result = 31 * result + DirectDrawUtils.hashCode(value.isCyclic());
    return result;
  }

  @Override
  public boolean equals(Object o) {
    if (o == this) {
      return true;
    }
    if (!(o instanceof GradientConst)) {
      return false;
    }
    GradientConst other = (GradientConst) o;
    return value.getPoint1().equals(other.value.getPoint1())
        && value.getPoint2().equals(other.value.getPoint2())
        && value.getColor1().equals(other.value.getColor1())
        && value.getColor2().equals(other.value.getColor2())
        && value.isCyclic() == other.value.isCyclic();
  }
}
