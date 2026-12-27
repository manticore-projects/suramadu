package org.webswing.directdraw.model;

import org.webswing.directdraw.DirectDraw;

import java.util.Arrays;

/**
 * <u>Holder for mutable values</u> that should be serialized immediately as they could be modified
 * from the outer code.
 */
public abstract class MutableDrawConstantHolder<T> extends DrawConstant<T> {

  protected final byte[] message;
  private final int hash;

  public MutableDrawConstantHolder(DirectDraw context, T value) {
    super(context);
    this.message = buildMessage(value);
    this.hash = 31 * getClass().hashCode() + Arrays.hashCode(message);
  }

  protected abstract byte[] buildMessage(T value);

  @Override
  public final byte[] toMessage() {
    return message;
  }

  @Override
  public final int hashCode() {
    return hash;
  }

  /** The class matters, since a rectangle and an ellipse can have the same bytes. */
  @Override
  public final boolean equals(Object o) {
    return o == this || o instanceof MutableDrawConstantHolder<?> other
        && getClass() == other.getClass() && Arrays.equals(message, other.message);
  }
}
