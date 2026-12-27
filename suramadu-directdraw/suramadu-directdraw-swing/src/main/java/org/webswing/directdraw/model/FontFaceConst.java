package org.webswing.directdraw.model;

import com.google.protobuf.ByteString;
import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.Directdraw.FontFaceProto;
import org.webswing.directdraw.util.DirectDrawUtils;
import org.webswing.directdraw.util.FontData;

import java.awt.Font;

public class FontFaceConst extends ImmutableDrawConstantHolder<Font> {

  public FontFaceConst(DirectDraw context, Font value) {
    super(context, get(value));
  }

  @Override
  public String getFieldName() {
    return "fontFace";
  }

  @Override
  public FontFaceProto toMessage() {
    FontFaceProto.Builder ffb = FontFaceProto.newBuilder();
    String fileName = getContext().getServices().getFileForFont(getValue());
    ffb.setName(DirectDrawUtils.fontNameFromFile(fileName, getValue()));
    ffb.setFont(ByteString.EMPTY);
    String hash = FontData.knownHash(fileName);
    try {
      if (!getContext().isFontCached(hash)) {
        FontData data = FontData.load(fileName);
        hash = data.hash();
        if (!getContext().isFontCached(hash)) {
          ffb.setFont(ByteString.copyFrom(data.bytes()));
        }
      }
      ffb.setHash(hash);
    } catch (Exception e) {
      e.printStackTrace();
    }
    FontFaceProto fontface = ffb.build();
    return fontface;
  }

}
