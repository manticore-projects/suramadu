package org.webswing.server.api.services.websocket.util;

import javax.websocket.Extension;
import java.util.List;

/** Without {@code permessage-deflate}: compressed data only gets larger and costs time. */
public class WireWebSocketConfigurator extends BrowserWebSocketConfigurator {

  @Override
  public List<Extension> getNegotiatedExtensions(List<Extension> installed,
      List<Extension> requested) {
    return List.of();
  }
}
