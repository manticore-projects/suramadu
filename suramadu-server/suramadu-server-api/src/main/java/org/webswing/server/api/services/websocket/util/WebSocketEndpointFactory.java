package org.webswing.server.api.services.websocket.util;

import org.webswing.server.api.services.sessionpool.SessionPoolHolderService;
import org.webswing.server.api.services.websocket.WebSocketService;
import org.webswing.server.api.services.websocket.impl.AdminConsoleWebSocketConnectionImpl;
import org.webswing.server.api.services.websocket.impl.ApplicationWebSocketConnectionImpl;
import org.webswing.server.api.services.websocket.impl.BrowserWebSocketConnectionImpl;
import org.webswing.server.api.services.websocket.impl.RecordingPlaybackWebSocketConnectionImpl;
import org.webswing.server.api.services.websocket.impl.WireWebSocketConnectionImpl;

/**
 * Creates the WebSocket endpoints, one instance per connection. The servlet container only knows
 * the endpoint classes, so the services they need are kept here.
 */
public final class WebSocketEndpointFactory {

  private static volatile WebSocketService webSocketService;
  private static volatile SessionPoolHolderService sessionPoolHolderService;

  private WebSocketEndpointFactory() {}

  /** Called at server start, before the first connection. */
  public static void init(WebSocketService webSocketService,
      SessionPoolHolderService sessionPoolHolderService) {
    WebSocketEndpointFactory.webSocketService = webSocketService;
    WebSocketEndpointFactory.sessionPoolHolderService = sessionPoolHolderService;
  }

  static <T> T create(Class<T> endpointClass) throws InstantiationException {
    if (webSocketService == null) {
      throw new InstantiationException("Server is not initialized");
    }
    return endpointClass.cast(newEndpoint(endpointClass));
  }

  private static Object newEndpoint(Class<?> endpointClass) throws InstantiationException {
    if (endpointClass == BrowserWebSocketConnectionImpl.class) {
      return new BrowserWebSocketConnectionImpl(webSocketService, sessionPoolHolderService);
    }
    if (endpointClass == WireWebSocketConnectionImpl.class) {
      return new WireWebSocketConnectionImpl(webSocketService, sessionPoolHolderService);
    }
    if (endpointClass == ApplicationWebSocketConnectionImpl.class) {
      return new ApplicationWebSocketConnectionImpl(sessionPoolHolderService);
    }
    if (endpointClass == AdminConsoleWebSocketConnectionImpl.class) {
      return new AdminConsoleWebSocketConnectionImpl(sessionPoolHolderService);
    }
    if (endpointClass == RecordingPlaybackWebSocketConnectionImpl.class) {
      return new RecordingPlaybackWebSocketConnectionImpl(webSocketService);
    }
    throw new InstantiationException("Unknown endpoint " + endpointClass.getName());
  }
}
