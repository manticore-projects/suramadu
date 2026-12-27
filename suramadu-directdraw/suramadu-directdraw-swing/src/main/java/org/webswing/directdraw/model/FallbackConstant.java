package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;

public class FallbackConstant<T> extends ImmutableDrawConstantHolder<T> {
  public FallbackConstant(DirectDraw context, T value) {
    super(context, value);
  }

  @Override
  public int getFieldNumber() {
    return 0;
  }

  @Override
  public byte[] toMessage() {
    return null;
  }
}
