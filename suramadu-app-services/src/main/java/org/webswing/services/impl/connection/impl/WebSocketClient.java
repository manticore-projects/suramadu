package org.webswing.services.impl.connection.impl;

import org.webswing.Constants;
import org.webswing.server.common.util.CommonUtil;
import org.webswing.util.AppLogger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * One websocket connection from the application to the server, based on {@link java.net.http}.
 * <p>
 * A message is sent completely before the next one starts, and no call blocks without a time limit.
 * {@link Handler#onClose} is called exactly once per connection, however it ends: closed by either
 * side, broken network or stalled send.
 */
final class WebSocketClient implements WebSocket.Listener {

  interface Handler {
    /** A complete message. Messages arrive one after the other, on a background thread. */
    void onMessage(byte[] message);

    void onClose(int code, String reason);
  }

  static final int NORMAL_CLOSURE = WebSocket.NORMAL_CLOSURE;
  /** RFC 6455: the connection ended without a close message. */
  static final int CLOSED_ABNORMALLY = 1006;

  private static final String OBFUSCATE = "OBF:";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
  private static final long CLOSE_TIMEOUT_MS = 2000;
  private static final int MAX_CLOSE_REASON_BYTES = 123;

  private static HttpClient client;

  private final Handler handler;
  private final Object sendLock = new Object();
  private final AtomicBoolean closed = new AtomicBoolean();
  private WebSocket webSocket;
  private ByteArrayOutputStream partialMessage = new ByteArrayOutputStream();

  private WebSocketClient(Handler handler) {
    this.handler = handler;
  }

  /**
   * Opens a connection. Nothing is received before {@link #startReceiving} is called.
   */
  static WebSocketClient connect(URI uri, Handler handler) throws IOException {
    WebSocketClient connection = new WebSocketClient(handler);
    CompletableFuture<WebSocket> pending = getClient(uri).newWebSocketBuilder()
        .connectTimeout(CONNECT_TIMEOUT).buildAsync(uri, connection);
    try {
      connection.webSocket =
          getUninterruptibly(pending, CONNECT_TIMEOUT.toMillis() + CLOSE_TIMEOUT_MS);
      return connection;
    } catch (TimeoutException e) {
      pending.cancel(true);
      throw new IOException("Timeout connecting to " + uri, e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof WebSocketHandshakeException h && h.getResponse() != null) {
        throw new IOException("Server refused the websocket, HTTP status "
            + h.getResponse().statusCode(), cause);
      }
      throw new IOException(cause.toString(), cause);
    }
  }

  void startReceiving() {
    webSocket.request(1);
  }

  boolean isOpen() {
    return !closed.get();
  }

  /**
   * Sends one message and waits until it is written.
   *
   * @throws IOException if it could not be written within the time limit. The connection is unusable
   *         then and has been dropped.
   */
  void send(byte[] message, long timeoutMs) throws IOException {
    Throwable failure;
    synchronized (sendLock) {
      if (closed.get()) {
        throw new IOException("Connection is closed");
      }
      try {
        getUninterruptibly(webSocket.sendBinary(ByteBuffer.wrap(message), true), timeoutMs);
        return;
      } catch (TimeoutException e) {
        failure = new IOException("Send timed out after " + timeoutMs + "ms", e);
      } catch (ExecutionException e) {
        failure = e.getCause();
      }
    }
    // outside the lock: the handler may take its time or start a new connection
    webSocket.abort();
    notifyClosed(CLOSED_ABNORMALLY, failure.getMessage());
    throw failure instanceof IOException e ? e : new IOException(failure);
  }

  /** Tells the server why and closes the connection. */
  void close(int code, String reason) {
    if (closed.get()) {
      return;
    }
    try {
      getUninterruptibly(webSocket.sendClose(code, limitReason(reason)), CLOSE_TIMEOUT_MS);
    } catch (ExecutionException | TimeoutException | RuntimeException e) {
      AppLogger.debug("Close message not sent", e);
      webSocket.abort();
    }
    // the server's answer is not worth waiting for, it may be gone already
    notifyClosed(code, reason);
  }

  private void notifyClosed(int code, String reason) {
    if (closed.compareAndSet(false, true)) {
      handler.onClose(code, reason == null ? "" : reason);
    }
  }

  /** Replaces the default, which would receive messages before {@link #startReceiving}. */
  @Override
  public void onOpen(WebSocket ws) {}

  @Override
  public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
    byte[] bytes = new byte[data.remaining()];
    data.get(bytes);
    partialMessage.writeBytes(bytes);
    if (last) {
      byte[] message = partialMessage.toByteArray();
      partialMessage = new ByteArrayOutputStream();
      if (!closed.get()) {
        try {
          handler.onMessage(message);
        } catch (Throwable t) {
          // one message that cannot be handled must not end the connection
          AppLogger.error("Error processing message from server", t);
        }
      }
    }
    ws.request(1);
    return null;
  }

  @Override
  public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
    notifyClosed(code, reason);
    return null; // the JDK answers the server's close message
  }

  @Override
  public void onError(WebSocket ws, Throwable error) {
    AppLogger.debug("Websocket error", error);
    notifyClosed(CLOSED_ABNORMALLY, error.toString());
  }

  /**
   * An interrupted application thread must not leave a half finished send behind, because the next
   * one would be refused. The wait is limited, and the interrupt is passed on afterwards.
   */
  private static <T> T getUninterruptibly(Future<T> future, long timeoutMs)
      throws ExecutionException, TimeoutException {
    boolean interrupted = false;
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
    try {
      while (true) {
        try {
          return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static String limitReason(String reason) {
    String result = reason == null ? "" : reason;
    while (result.getBytes(StandardCharsets.UTF_8).length > MAX_CLOSE_REASON_BYTES) {
      result = result.substring(0, result.length() - 1);
    }
    return result;
  }

  private static synchronized HttpClient getClient(URI uri) throws IOException {
    if (client == null) {
      HttpClient.Builder builder =
          HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).executor(createExecutor());
      if ("wss".equalsIgnoreCase(uri.getScheme())) {
        try {
          builder.sslContext(createSslContext());
        } catch (GeneralSecurityException e) {
          throw new IOException("Failed to set up TLS for the server connection", e);
        }
      }
      String proxy = System.getProperty(Constants.WEBSOCKET_CLIENT_PROXY_URI);
      if (proxy != null) {
        URI proxyUri = URI.create(proxy);
        builder.proxy(
            ProxySelector.of(new InetSocketAddress(proxyUri.getHost(), proxyUri.getPort())));
      }
      client = builder.build();
    }
    return client;
  }

  /**
   * Messages from the server are processed on these threads, so they need the class loader and the
   * thread group (AWT keeps its application context there) of the thread starting the application.
   */
  private static ExecutorService createExecutor() {
    ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
    ThreadGroup group = Thread.currentThread().getThreadGroup();
    AtomicInteger count = new AtomicInteger();
    return Executors.newCachedThreadPool(task -> {
      Thread thread = new Thread(group, task, "Webswing websocket " + count.incrementAndGet());
      thread.setDaemon(true);
      thread.setContextClassLoader(classLoader);
      return thread;
    });
  }

  private static SSLContext createSslContext() throws GeneralSecurityException, IOException {
    String truststore = System.getProperty(Constants.WEBSOCKET_CLIENT_TRUSTSTORE);
    boolean verifyHost =
        !Boolean.getBoolean(Constants.WEBSOCKET_CLIENT_HOSTNAME_VERIFIER_DISABLED);
    if (truststore == null && verifyHost) {
      return SSLContext.getDefault();
    }

    File truststoreFile = null;
    if (truststore != null) {
      try {
        truststoreFile = CommonUtil.getValidFile(truststore);
      } catch (IOException e) {
        AppLogger.error("Truststore for the server connection not found, using the JVM's own", e);
      }
    }
    KeyStore trusted = truststoreFile == null ? null
        : loadKeyStore(truststoreFile,
            System.getProperty(Constants.WEBSOCKET_CLIENT_TRUSTSTORE_TYPE),
            System.getProperty(Constants.WEBSOCKET_CLIENT_TRUSTSTORE_PWD));
    TrustManagerFactory factory =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    factory.init(trusted);
    TrustManager[] trustManagers = factory.getTrustManagers();
    if (!verifyHost) {
      for (int i = 0; i < trustManagers.length; i++) {
        if (trustManagers[i] instanceof X509TrustManager x509) {
          trustManagers[i] = new AnyHostTrustManager(x509);
        }
      }
    }
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(clientKeys(), trustManagers, null);
    return context;
  }

  /** Client certificate from the JVM's standard settings, for servers that ask for one. */
  private static KeyManager[] clientKeys() throws GeneralSecurityException, IOException {
    String keystore = System.getProperty("javax.net.ssl.keyStore");
    if (keystore == null || keystore.isEmpty() || "NONE".equals(keystore)) {
      return null;
    }
    String password = System.getProperty("javax.net.ssl.keyStorePassword", "");
    KeyManagerFactory factory =
        KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    factory.init(loadKeyStore(new File(keystore), System.getProperty("javax.net.ssl.keyStoreType"),
        password), password.toCharArray());
    return factory.getKeyManagers();
  }

  private static KeyStore loadKeyStore(File file, String type, String password)
      throws GeneralSecurityException, IOException {
    char[] chars = password == null ? null : deobfuscate(password).toCharArray();
    if (type == null) {
      return KeyStore.getInstance(file, chars); // detects the format
    }
    KeyStore store = KeyStore.getInstance(type);
    try (InputStream in = new FileInputStream(file)) {
      store.load(in, chars);
    }
    return store;
  }

  static String deobfuscate(String s) {
    if (!s.startsWith(OBFUSCATE)) {
      return s;
    }
    s = s.substring(OBFUSCATE.length());

    byte[] b = new byte[s.length() / 2];
    int l = 0;
    for (int i = 0; i < s.length(); i += 4) {
      if (s.charAt(i) == 'U') {
        i++;
        String x = s.substring(i, i + 4);
        int i0 = Integer.parseInt(x, 36);
        byte bx = (byte) (i0 >> 8);
        b[l++] = bx;
      } else {
        String x = s.substring(i, i + 4);
        int i0 = Integer.parseInt(x, 36);
        int i1 = i0 / 256;
        int i2 = i0 % 256;
        byte bx = (byte) ((i1 + i2 - 254) / 2);
        b[l++] = bx;
      }
    }

    return new String(b, 0, l, StandardCharsets.UTF_8);
  }

  /**
   * Checks the certificate chain, but not that the certificate belongs to the host. The JDK only has
   * a switch for the whole JVM, which would affect the HTTPS connections of the application too.
   */
  private static final class AnyHostTrustManager extends X509ExtendedTrustManager {
    private final X509TrustManager delegate;

    AnyHostTrustManager(X509TrustManager delegate) {
      this.delegate = delegate;
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType)
        throws CertificateException {
      delegate.checkServerTrusted(chain, authType);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
        throws CertificateException {
      delegate.checkServerTrusted(chain, authType);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
        throws CertificateException {
      delegate.checkServerTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType)
        throws CertificateException {
      delegate.checkClientTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
        throws CertificateException {
      delegate.checkClientTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
        throws CertificateException {
      delegate.checkClientTrusted(chain, authType);
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
      return delegate.getAcceptedIssuers();
    }
  }

}
