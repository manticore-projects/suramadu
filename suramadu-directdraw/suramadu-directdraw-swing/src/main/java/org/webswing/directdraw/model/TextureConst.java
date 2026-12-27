package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;
import org.webswing.directdraw.proto.MessageReader;
import org.webswing.directdraw.proto.MessageWriter;

import java.awt.TexturePaint;

public class TextureConst extends MutableDrawConstantHolder<TexturePaint> {

  public TextureConst(DirectDraw context, TexturePaint value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 17;
  }

  @Override
  protected byte[] buildMessage(TexturePaint value) {
    byte[] image = new ImageConst(getContext(), value.getImage()).toMessage();
    return new MessageWriter(image.length + 32).bytes(1, image)
        .bytes(2, new RectangleConst(getContext(), value.getAnchorRect()).toMessage())
        .toByteArray();
  }

  @Override
  public TexturePaint getValue() {
    MessageReader in = new MessageReader(message);
    in.next();
    byte[] image = in.bytes();
    in.next();
    return new TexturePaint(ImageConst.getValue(image), RectangleConst.getValue(in.bytes()));
  }
}
