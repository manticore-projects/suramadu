package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageWriter;
import org.webswing.directdraw.util.DirectDrawUtils;
import org.webswing.directdraw.util.FontData;

import java.awt.Font;

public class FontFaceConst extends ImmutableDrawConstantHolder<Font> {

  public FontFaceConst(DirectDraw context, Font value) {
    super(context, get(value));
  }

  @Override
  public int getFieldNumber() {
    return 0;
  }

  @Override
  public byte[] toMessage() {
    String fileName = getContext().getServices().getFileForFont(getValue());
    byte[] font = new byte[0];
    String hash = FontData.knownHash(fileName);
    try {
      if (!getContext().isFontCached(hash)) {
        FontData data = FontData.load(fileName);
        hash = data.hash();
        if (!getContext().isFontCached(hash)) {
          font = data.bytes();
        }
      }
    } catch (Exception e) {
      e.printStackTrace();
      hash = null;
    }
    MessageWriter model = new MessageWriter(font.length + 128);
    model.bytes(1, utf8(DirectDrawUtils.fontNameFromFile(fileName, getValue())));
    model.bytes(2, font);
    if (hash != null) {
      model.bytes(4, utf8(hash));
    }
    return model.toByteArray();
  }

}
