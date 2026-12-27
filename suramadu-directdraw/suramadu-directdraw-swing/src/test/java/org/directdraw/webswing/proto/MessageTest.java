package org.directdraw.webswing.proto;

import org.junit.jupiter.api.Test;
import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.model.*;
import org.webswing.directdraw.proto.InstructionProto;

import java.awt.*;
import java.awt.MultipleGradientPaint.CycleMethod;
import java.awt.geom.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** The bytes come from protobuf-java 3.25.9, which was used before. */
class MessageTest {

  private final DirectDraw dd = new DirectDraw();

  private static void check(DrawConstant<?> constant, String expected) {
    assertEquals(expected, HexFormat.of().formatHex(constant.toMessage()),
        constant.getClass().getSimpleName());
  }

  @Test
  void shapes() {
    Rectangle2D rectangle = new Rectangle2D.Float(1, -2, 3.5f, 0);
    check(new RectangleConst(dd, rectangle), "0d0000803f15000000c01d000060402500000000");
    assertEquals(rectangle, new RectangleConst(dd, rectangle).getValue());
    Ellipse2D ellipse = new Ellipse2D.Float(1, -2, 3.5f, 0);
    check(new EllipseConst(dd, ellipse), "0d0000803f15000000c01d000060402500000000");
    assertEquals(ellipse, new EllipseConst(dd, ellipse).getValue());
    RoundRectangle2D round = new RoundRectangle2D.Float(1, 2, 3, 4, 5, 6);
    check(new RoundRectangleConst(dd, round),
        "0d0000803f15000000401d0000404025000080402d0000a040350000c040");
    assertEquals(round, new RoundRectangleConst(dd, round).getValue());
    Arc2D arc = new Arc2D.Float(1, 2, 3, 4, 45, 90, Arc2D.PIE);
    check(new ArcConst(dd, arc),
        "0d0000803f15000000401d0000404025000080402d00003442350000b4423802");
    assertEquals(arc, new ArcConst(dd, arc).getValue());
  }

  @Test
  void path() {
    Path2D path = new Path2D.Float(Path2D.WIND_EVEN_ODD);
    path.moveTo(1, 2);
    path.lineTo(3, 4);
    path.quadTo(5, 6, 7, 8);
    path.curveTo(9, 10, 11, 12, 13, 14);
    path.closePath();
    check(new PathConst(dd, path),
        "0801100010011002100310041d0000803f1d000000401d000040401d000080401d0000a0401d0000"
            + "c0401d0000e0401d000000411d000010411d000020411d000030411d000040411d000050411d0000"
            + "6041");
    Shape copy = new PathConst(dd, path).getValue();
    assertEquals(new PathConst(dd, path), new PathConst(dd, copy));
  }

  @Test
  void transform() {
    AffineTransform transform = new AffineTransform(1, 0.5, 0, 2, -20, 0);
    check(new TransformConst(dd, transform), "150000003f25000000402d0000a0c1");
    assertEquals(transform, new TransformConst(dd, transform).getValue());
    check(new TransformConst(dd, new AffineTransform()), "");
    assertEquals(new AffineTransform(), new TransformConst(dd, new AffineTransform()).getValue());
  }

  @Test
  void colorsAndStrokes() {
    Color a = new Color(1, 2, 3, 4);
    Color b = Color.WHITE;
    float[] fractions = {0, 0.5f};
    Color[] colors = {a, b};
    check(new ColorConst(dd, a), "0d04030201");
    check(new GradientConst(dd, new GradientPaint(-1, 2, a, 300, 4, b, true)),
        "0801100418d80420082d040302012dffffffff3500000000350000803f3802");
    check(
        new LinearGradientConst(dd,
            new LinearGradientPaint(-1, 2, 300, 4, fractions, colors, CycleMethod.REFLECT)),
        "0801100418d80420082d040302012dffffffff2dffffffff3500000000350000003f350000803f38" + "01");
    check(
        new RadialGradientConst(dd,
            new RadialGradientPaint(1, 2, 3, -4, 5, fractions, colors, CycleMethod.REPEAT)),
        "080210041807200a2806350403020135ffffffff35ffffffff3d000000003d0000003f3d0000803f"
            + "4002");
    check(new CompositeConst(dd, AlphaComposite.SrcOver), "0803");
    check(new CompositeConst(dd, AlphaComposite.DstAtop.derive(0.5f)), "080b150000003f");
    check(new StrokeConst(dd, new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_BEVEL, 3,
        new float[] {4, 5}, 6)), "0d000000401500004040180220012d000080402d0000a040350000c040");
  }

  @Test
  void numbersAndText() {
    check(new PointsConst(dd, 0, -1, 1, 300, Integer.MIN_VALUE), "08000801080208d80408ffffffff0f");
    check(new CombinedConst(dd, 0, 127, 128, -1), "0800087f08800108ffffffff0f");
    check(new StringConst(dd, "Größe"), "4772c3b6c39f65");
  }

  @Test
  void sameBytesOfAnotherShapeAreNotEqual() {
    assertNotEquals(new RectangleConst(dd, new Rectangle(1, 2, 3, 4)),
        new EllipseConst(dd, new Ellipse2D.Float(1, 2, 3, 4)));
  }

  @Test
  void instructionsAreInTheOrderOfTheDefinition() throws Exception {
    String proto = Files.readString(Path.of("../src/proto/javascript/directdraw.proto"));
    String list = proto.substring(proto.indexOf("enum InstructionProto {"));
    Matcher value =
        Pattern.compile("(\\w+) = (\\d+);").matcher(list.substring(0, list.indexOf('}')));
    List<String> names = new ArrayList<>();
    while (value.find()) {
      assertEquals(names.size(), Integer.parseInt(value.group(2)));
      names.add(value.group(1));
    }
    assertEquals(names, Arrays.stream(InstructionProto.values()).map(Enum::name).toList());
  }
}
