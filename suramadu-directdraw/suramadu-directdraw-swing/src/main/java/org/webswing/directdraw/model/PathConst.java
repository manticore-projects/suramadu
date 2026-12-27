package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.Shape;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;

public class PathConst extends MutableDrawConstantHolder<Shape> {

  private static final int WINDING_ODD = 1;
  private static final int TYPE = 2;
  private static final int POINTS = 3;

  public PathConst(DirectDraw context, Shape value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 6;
  }

  @Override
  protected byte[] buildMessage(Shape value) {
    PathIterator iterator = value.getPathIterator(null);
    MessageWriter model = new MessageWriter();
    MessageWriter coordinates = new MessageWriter();
    model.uint32(WINDING_ODD, iterator.getWindingRule() == PathIterator.WIND_EVEN_ODD ? 1 : 0);
    double[] points = new double[6];
    while (!iterator.isDone()) {
      int type = iterator.currentSegment(points); // the numbers are those of PathIterator
      model.uint32(TYPE, type);
      for (int i = 0; i < getPointCount(type); i++) {
        coordinates.float32(POINTS, (float) points[i]);
      }
      iterator.next();
    }
    return model.append(coordinates).toByteArray();
  }

  private int getPointCount(int segmentType) {
    switch (segmentType) {
      case PathIterator.SEG_MOVETO:
      case PathIterator.SEG_LINETO:
        return 2;
      case PathIterator.SEG_QUADTO:
        return 4;
      case PathIterator.SEG_CUBICTO:
        return 6;
      case PathIterator.SEG_CLOSE:
      default:
        return 0;
    }
  }

  @Override
  public Shape getValue() {
    Path2D.Float path = new Path2D.Float();
    int[] types = new int[message.length / 2]; // a type takes two bytes, a coordinate five
    float[] pts = new float[message.length / 5];
    int typeCount = 0;
    int pointCount = 0;
    MessageReader in = new MessageReader(message);
    while (in.next()) {
      switch (in.field()) {
        case WINDING_ODD -> path.setWindingRule(
            in.varint() == 1 ? PathIterator.WIND_EVEN_ODD : PathIterator.WIND_NON_ZERO);
        case TYPE -> types[typeCount++] = in.varint();
        default -> pts[pointCount++] = in.float32();
      }
    }
    int p = 0;
    for (int i = 0; i < typeCount; i++) {
      switch (types[i]) {
        case PathIterator.SEG_MOVETO -> path.moveTo(pts[p], pts[p + 1]);
        case PathIterator.SEG_LINETO -> path.lineTo(pts[p], pts[p + 1]);
        case PathIterator.SEG_QUADTO -> path.quadTo(pts[p], pts[p + 1], pts[p + 2], pts[p + 3]);
        case PathIterator.SEG_CUBICTO -> path.curveTo(pts[p], pts[p + 1], pts[p + 2], pts[p + 3],
            pts[p + 4], pts[p + 5]);
        default -> path.closePath();
      }
      p += getPointCount(types[i]);
    }
    return path;
  }
}
