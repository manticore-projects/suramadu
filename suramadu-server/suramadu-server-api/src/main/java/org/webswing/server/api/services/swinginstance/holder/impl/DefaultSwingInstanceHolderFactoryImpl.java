package org.webswing.server.api.services.swinginstance.holder.impl;

import org.webswing.server.api.services.swinginstance.holder.SwingInstanceHolder;
import org.webswing.server.api.services.swinginstance.holder.SwingInstanceHolderFactory;

public class DefaultSwingInstanceHolderFactoryImpl implements SwingInstanceHolderFactory {

  public DefaultSwingInstanceHolderFactoryImpl() {}

  @Override
  public SwingInstanceHolder createInstanceHolder() {
    return new DefaultSwingInstanceHolderImpl();
  }
}
