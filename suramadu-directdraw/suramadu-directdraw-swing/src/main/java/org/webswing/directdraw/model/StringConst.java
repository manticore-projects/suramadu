package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;

public class StringConst extends ImmutableDrawConstantHolder<String> {

  public StringConst(DirectDraw context, String value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 5;
  }

  @Override
  public byte[] toMessage() {
    return utf8(getValue());
  }
}
