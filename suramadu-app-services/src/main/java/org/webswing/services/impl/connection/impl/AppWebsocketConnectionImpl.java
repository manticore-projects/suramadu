package org.webswing.services.impl.connection.impl;

import org.webswing.Constants;
import org.webswing.model.SyncObjectResponse;
import org.webswing.model.app.in.ServerToAppFrameMsgIn;
import org.webswing.model.app.out.AppHandshakeMsgOut;
import org.webswing.model.app.out.AppToServerFrameMsgOut;
import org.webswing.model.appframe.in.AppFrameMsgIn;
import org.webswing.model.common.in.RecordingStatusEnum;
import org.webswing.server.common.util.JwtUtil;
import org.webswing.services.impl.connection.ServerConnection;
import org.webswing.toolkit.util.Util;
import org.webswing.util.AppLogger;
import org.webswing.util.ClassLoaderUtil;
import org.webswing.util.ProtoMapper;

import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

public class AppWebsocketConnectionImpl implements ServerConnection {

  private static int maxReconnectRetries = 5;
  private static long messageTimeout = Long.getLong(Constants.WEBSOCKET_MESSAGE_TIMEOUT,
      Constants.WEBSOCKET_MESSAGE_TIMEOUT_DEFAULT);
  private static long syncTimeout = Long.getLong(Constants.SWING_START_SYS_PROP_SYNC_TIMEOUT,
      Constants.SWING_START_SYS_PROP_SYNC_TIMEOUT_DEFAULT_VALUE);

  /**
   * Hard upper bound on how long a single outbound frame may block the calling thread. Sends happen
   * on the EDT and on the paint dispatcher, so an unbounded wait for a server that went away without
   * closing the TCP connection would freeze the whole application, and leave it behind as an orphan
   * that the server can never reap.
   */
  private static final long SEND_TIMEOUT_MS = Long.getLong("webswing.websocket.sendTimeoutMs",
      messageTimeout > 0 ? messageTimeout : 30000L);

  private ProtoMapper protoMapper = new ProtoMapper(ProtoMapper.PROTO_PACKAGE_SERVER_APP_FRAME,
      ProtoMapper.PROTO_PACKAGE_SERVER_APP_FRAME, ClassLoaderUtil.getServiceClassLoader());

  private String serverUrl;
  private MessageListener messageListener;
  private volatile WebSocketClient connection;

  private Map<String, SyncObjectResponse> syncCallResposeMap =
      Collections.synchronizedMap(new ConcurrentHashMap<>());

  private Timer reconnectTimer = new Timer(true);
  private AtomicBoolean reconnectScheduled = new AtomicBoolean(false);
  private AtomicBoolean interruptReconnect = new AtomicBoolean(false);

  public AppWebsocketConnectionImpl() {}

  public void initialize(String serverUrl, MessageListener messageListener) throws Exception {
    this.serverUrl = serverUrl;
    this.messageListener = messageListener;
    resetTimer();

    connect();
  }

  private void connect() throws Exception {
    if (reconnectScheduled.get()) {
      resetTimer();
    }

    AppLogger.info("Starting websocket connection to server [" + serverUrl + "].");
    try {
      WebSocketClient client = open();
      connection = client; // before the first message arrives, it may be answered at once
      client.startReceiving();
    } catch (Exception e) {
      AppLogger.error("Failed to connect websocket to server [" + serverUrl + "]!", e.getMessage());
      AppLogger.debug(e.getMessage(), e);
      throw e;
    }
  }

  /**
   * Opens a connection and identifies the application. Other threads can use the connection only
   * after that, because the server drops an application whose first message is not the handshake.
   */
  private WebSocketClient open() throws Exception {
    // decides between "failed to connect" (reported by the exception) and "closed later"
    AtomicBoolean settled = new AtomicBoolean(false);
    WebSocketClient client =
        WebSocketClient.connect(URI.create(serverUrl), new WebSocketClient.Handler() {
          @Override
          public void onMessage(byte[] message) {
            receive(message);
          }

          @Override
          public void onClose(int code, String reason) {
            if (!settled.compareAndSet(false, true)) {
              closed(code, reason);
            }
          }
        });
    AppLogger.info("Websocket connection opened to server [" + serverUrl + "].");

    AppHandshakeMsgOut handshake = new AppHandshakeMsgOut();
    try {
      handshake.setSecretMessage(JwtUtil.createHandshakeToken());
    } catch (Exception e) {
      AppLogger.error("Could not create secret message! Disconnecting...", e);
      client.close(WebSocketClient.NORMAL_CLOSURE, "Connection not secured!");
      throw e;
    }
    AppToServerFrameMsgOut msgOut = new AppToServerFrameMsgOut();
    msgOut.setHandshake(handshake);
    client.send(protoMapper.encodeProto(msgOut), SEND_TIMEOUT_MS);

    if (!settled.compareAndSet(false, true)) {
      throw new IOException("Connection closed during the handshake");
    }
    return client;
  }

  private void receive(byte[] message) {
    try {
      ServerToAppFrameMsgIn msgIn = protoMapper.decodeProto(message, ServerToAppFrameMsgIn.class);
      if (msgIn != null) {
        messageListener.onMessage(msgIn);
      }
    } catch (IOException e) {
      AppLogger.error("Could not decode proto message from server [" + serverUrl + "]!", e);
    }
  }

  private void closed(int code, String reason) {
    AppLogger.info("Websocket closed to server [" + serverUrl + "], close code [" + code
        + "], reason [" + reason + "]!");

    if (!Util.getWebToolkit().getSessionWatchdog().isTerminated()) {
      scheduleReconnect(0);
    }
  }

  private void scheduleReconnect(int retry) {
    if (retry >= maxReconnectRetries) {
      return;
    }

    if (reconnectScheduled.get()) {
      resetTimer();
    } else {
      interruptReconnect.set(false);
    }

    reconnectTimer.schedule(new TimerTask() {
      @Override
      public void run() {
        reconnectScheduled.set(false);
        if (interruptReconnect.get()) {
          interruptReconnect.set(false);
          return;
        }
        try {
          connect();
        } catch (Exception e) {
          scheduleReconnect(retry + 1);
        }
      }
    }, 1000);
  }

  private void resetTimer() {
    reconnectTimer.cancel();
    reconnectTimer = new Timer(true);
    interruptReconnect.set(true);
  }

  @Override
  public void handleSyncMessageResult(ServerToAppFrameMsgIn msgIn, AppFrameMsgIn frame) {
    String correlationId = null;
    if (msgIn.getApiCallResult() != null && msgIn.getApiCallResult().getCorrelationId() != null) {
      correlationId = msgIn.getApiCallResult().getCorrelationId();
    } else if (frame.getJsResponse() != null && frame.getJsResponse().getCorrelationId() != null) {
      correlationId = frame.getJsResponse().getCorrelationId();
    } else if (frame.getJavaRequest() != null
        && frame.getJavaRequest().getCorrelationId() != null) {
      correlationId = frame.getJavaRequest().getCorrelationId();
    } else if (frame.getPixelsResponse() != null
        && frame.getPixelsResponse().getCorrelationId() != null) {
      correlationId = frame.getPixelsResponse().getCorrelationId();
    }

    if (syncCallResposeMap.containsKey(correlationId)) {
      Object syncObject = syncCallResposeMap.get(correlationId);
      syncCallResposeMap.put(correlationId, new SyncObjectResponse(msgIn, frame));
      synchronized (syncObject) {
        syncObject.notifyAll();
      }
    } else {
      AppLogger.warn("No thread waiting for sync-ed message with id " + correlationId);
    }
  }

  @Override
  public void sendMessage(final AppToServerFrameMsgOut msgOut) {
    WebSocketClient current = connection;
    if (current == null || !current.isOpen()) {
      AppLogger.debug("Cannot send message, connection closed!");
      return;
    }

    if (Util.getWebToolkit().getRecordingStatus() == RecordingStatusEnum.RECORDING
        && msgOut.getAppFrameMsgOut() != null) {
      Util.getWebToolkit().recordFrame(msgOut.getAppFrameMsgOut());
    }

    try {
      current.send(protoMapper.encodeProto(msgOut), SEND_TIMEOUT_MS);
    } catch (IOException e) {
      // a failed send drops the connection, which schedules the reconnect
      AppLogger.error("Error sending msg to server [" + serverUrl + "]", e.getMessage());
      AppLogger.debug(e.getMessage(), e);
    }
  }

  @Override
  public SyncObjectResponse sendMessageSync(AppToServerFrameMsgOut msgOut, String correlationId)
      throws TimeoutException {
    SyncObjectResponse syncObject = new SyncObjectResponse();
    syncCallResposeMap.put(correlationId, syncObject);
    sendMessage(msgOut);
    SyncObjectResponse response = null;
    try {
      synchronized (syncObject) {
        if (syncCallResposeMap.get(correlationId) == syncObject) {
          syncObject.wait(syncTimeout);
        }
      }
    } catch (InterruptedException e) {
    }

    response = syncCallResposeMap.get(correlationId);
    syncCallResposeMap.remove(correlationId);
    if (response == syncObject) {
      throw new TimeoutException(
          "Call timed out after " + syncTimeout + " ms. Call id " + correlationId);
    }
    return response;
  }

  @Override
  public void close() {
    close("Closing connection. Application shutdown.");
  }

  @Override
  public void close(String reason) {
    AppLogger.info("Disconnecting websocket to server [" + serverUrl + "].");
    WebSocketClient current = connection;
    if (current != null) {
      current.close(WebSocketClient.NORMAL_CLOSURE, reason);
    }
  }

}
