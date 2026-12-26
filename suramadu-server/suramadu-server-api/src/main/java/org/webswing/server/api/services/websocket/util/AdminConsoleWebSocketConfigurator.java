package org.webswing.server.api.services.websocket.util;

import javax.websocket.server.ServerEndpointConfig;

public class AdminConsoleWebSocketConfigurator extends ServerEndpointConfig.Configurator {

  @Override
  public <T> T getEndpointInstance(Class<T> endpointClass) throws InstantiationException {
    return WebSocketEndpointFactory.create(endpointClass);
  }

}
