package org.webswing.server.api.services.websocket.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.webswing.model.Msg;
import org.webswing.server.api.services.sessionpool.SessionPoolHolderService;
import org.webswing.server.api.services.websocket.WebSocketService;
import org.webswing.server.api.services.websocket.util.WireWebSocketConfigurator;
import org.webswing.server.api.services.websocket.wire.WireConnection;

import javax.websocket.CloseReason;
import javax.websocket.CloseReason.CloseCodes;
import javax.websocket.EndpointConfig;
import javax.websocket.OnClose;
import javax.websocket.OnError;
import javax.websocket.OnMessage;
import javax.websocket.OnOpen;
import javax.websocket.PongMessage;
import javax.websocket.Session;
import javax.websocket.server.PathParam;
import javax.websocket.server.ServerEndpoint;
import java.io.IOException;
import java.util.List;

/** The connection to the browser in Suramadu's own format, see {@link WireConnection}. */
@ServerEndpoint(value = "/{appPath}/async/swing-wire",
    configurator = WireWebSocketConfigurator.class)
public class WireWebSocketConnectionImpl extends BrowserWebSocketConnectionImpl {

  private static final Logger log = LoggerFactory.getLogger(WireWebSocketConnectionImpl.class);

  /** The browser answers this code by connecting again with Protobuf. */
  private static final CloseReason WIRE_ERROR =
      new CloseReason(CloseCodes.NOT_CONSISTENT, "Wire format error");

  private final WireConnection wire = new WireConnection();
  private final Object writeLock = new Object();
  private List<byte[]> received = List.of();

  public WireWebSocketConnectionImpl(WebSocketService webSocketService,
      SessionPoolHolderService sessionPoolHolderService) {
    super(webSocketService, sessionPoolHolderService);
  }

  @Override
  protected int transmit(byte[] protobuf) throws IOException {
    synchronized (writeLock) { // the browser must receive the messages in the order of writing
      byte[] bytes;
      try {
        bytes = wire.write(protobuf);
      } catch (IOException e) {
        closeWhenDrained(WIRE_ERROR);
        throw e;
      }
      super.transmit(bytes);
      return bytes.length;
    }
  }

  @Override
  protected Msg decodeIncomingMessage(byte[] bytes) throws IOException {
    try {
      received = wire.read(bytes);
    } catch (IOException e) {
      log.error("Unreadable message from browser, session [{}]", session.getId(), e);
      closeWhenDrained(WIRE_ERROR);
      throw e;
    }
    return decodeNext();
  }

  @Override
  protected Msg decodeNext() throws IOException {
    if (received.isEmpty()) {
      return null;
    }
    byte[] next = received.get(0);
    received = received.subList(1, received.size());
    return super.decodeIncomingMessage(next);
  }

  // The container only looks for annotations in the endpoint class itself

  @Override
  @OnOpen
  public void onOpen(Session session, EndpointConfig config, @PathParam("appPath") String appPath) {
    super.onOpen(session, config, appPath);
  }

  @Override
  @OnMessage
  public void onMessage(Session session, byte[] bytes, boolean last) {
    super.onMessage(session, bytes, last);
  }

  @Override
  @OnMessage
  public void onPong(Session session, PongMessage pongMessage) {
    super.onPong(session, pongMessage);
  }

  @Override
  @OnClose
  public void onClose(Session session, CloseReason closeReason) {
    super.onClose(session, closeReason);
  }

  @Override
  @OnError
  public void onError(Session session, Throwable t) {
    super.onError(session, t);
  }
}
