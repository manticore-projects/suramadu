package org.webswing.server.api.services.swinginstance.impl;

import org.webswing.model.common.in.ConnectionHandshakeMsgIn;
import org.webswing.server.api.services.sessionpool.ServerSessionPoolConnector;
import org.webswing.server.api.services.sessionpool.SessionPoolHolderService;
import org.webswing.server.api.services.swinginstance.ConnectedSwingInstance;
import org.webswing.server.api.services.swinginstance.SwingInstanceFactory;
import org.webswing.server.api.services.swinginstance.SwingInstanceInfo;
import org.webswing.server.api.services.websocket.PrimaryWebSocketConnection;
import org.webswing.server.model.exception.WsException;

public class SwingInstanceFactoryImpl implements SwingInstanceFactory {

  public SwingInstanceFactoryImpl(SessionPoolHolderService sessionPoolHolderService) {}

  @Override
  public ConnectedSwingInstance create(PrimaryWebSocketConnection r, ConnectionHandshakeMsgIn h,
      SwingInstanceInfo instanceInfo, ServerSessionPoolConnector serverSessionPoolConnector)
      throws WsException {
    return new SwingInstanceImpl(r, h, instanceInfo, serverSessionPoolConnector);
  }

}
