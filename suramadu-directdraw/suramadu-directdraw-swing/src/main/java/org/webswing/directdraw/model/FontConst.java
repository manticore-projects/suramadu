package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;
import org.webswing.directdraw.util.DirectDrawUtils;
import org.webswing.directdraw.util.WebFontRegistry;

import java.awt.Font;

public class FontConst extends ImmutableDrawConstantHolder<Font> {

  public FontConst(DirectDraw context, Font value) {
    super(context, get(value));
  }

  @Override
  public int getFieldNumber() {
    return 7;
  }

  @Override
  public byte[] toMessage() {
    MessageWriter model = new MessageWriter(64);
    String fileName = getContext().getServices().getFileForFont(getValue());
    model.bytes(1, utf8(DirectDrawUtils.fontNameFromFile(fileName, getValue())));
    model.uint32(2, value.getStyle()); // the numbers are those of Font
    model.uint32(3, value.getSize());
    if (value.isTransformed()) {
      model.bytes(4, new TransformConst(getContext(), value.getTransform()).toMessage());
    }
    // registry fonts are always shipped as font faces, even when fontConfig fonts are "provided"
    boolean provided =
        Boolean.getBoolean(DirectDraw.FONTS_PROVIDED) && !WebFontRegistry.isKey(fileName);
    return model.uint32(5, provided ? 1 : 0).toByteArray();
  }

}
