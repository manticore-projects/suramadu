package org.webswing;

import org.eclipse.jetty.alpn.server.ALPNServerConnectionFactory;
import org.eclipse.jetty.compression.server.CompressionHandler;
// Jetty 12 EE8
import org.eclipse.jetty.ee8.webapp.WebAppContext;
import org.eclipse.jetty.ee8.websocket.javax.server.config.JavaxWebSocketServletContainerInitializer;
import org.eclipse.jetty.http2.server.HTTP2ServerConnectionFactory;
// Jetty 12 core
import org.eclipse.jetty.server.ConnectionFactory;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.LowResourceMonitor;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.server.handler.ErrorHandler;
import org.eclipse.jetty.util.StringUtil;
import org.eclipse.jetty.util.security.Password;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.webswing.util.AppLogger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.File;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.nio.channels.SocketChannel;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.util.ArrayList;
import java.util.List;

public class ServerMain {

    // -------- Stability tuning for flaky VPN (Netskope TH <-> NG) --------
    private static final long HTTP_IDLE_TIMEOUT_MS = 300_000L; // 5 min
    private static final long H2_STREAM_IDLE_TIMEOUT_MS = 300_000L;
    private static final long STOP_TIMEOUT_MS = 30_000L; // graceful drain
    private static final int ACCEPT_QUEUE_SIZE = 512;

    // Per-socket TCP keepalive — must be shorter than Netskope/firewall idle reaper
    private static final int TCP_KEEPIDLE_SEC = 45;
    private static final int TCP_KEEPINTVL_SEC = 15;
    private static final int TCP_KEEPCOUNT = 9;

    // TLS session resumption — when a connection IS killed, resumption avoids
    // a full handshake (1-RTT instead of 2-RTT, no key exchange).
    private static final int TLS_SESSION_CACHE_SIZE = 10_000;
    private static final int TLS_SESSION_TIMEOUT_SEC = 86_400; // 24h

    // Thread pool sized for many parallel Webswing sessions
    private static final int MAX_THREADS = 800;
    private static final int MIN_THREADS = 50;
    private static final int THREAD_IDLE_TIMEOUT_MS = 60_000;

    // All classes annotated with @ServerEndpoint. A new endpoint must be added here.
    private static final String WEBSOCKET_PACKAGE = "org.webswing.server.api.services.websocket.impl.";
    private static final String[] WEBSOCKET_ENDPOINTS = {
            "ApplicationWebSocketConnectionImpl", "BrowserWebSocketConnectionImpl",
            "WireWebSocketConnectionImpl",
            "AdminConsoleWebSocketConnectionImpl", "RecordingPlaybackWebSocketConnectionImpl"};

    static Server server;

    public static void main(String[] args) throws Exception {
        Configuration config = ConfigurationImpl.parse(args);
        System.out.println(config.toString());
        System.setProperty(Constants.SERVER_EMBEDED_FLAG, "true");
        // The HTTP port may be missing when only HTTPS is enabled
        String port = StringUtil.isBlank(config.getHttpPort()) ? config.getHttpsPort()
                                                               : config.getHttpPort();
        if (port != null) {
            System.setProperty(Constants.SERVER_PORT, port);
        }
        System.setProperty(Constants.SERVER_HOST, config.getHost());
        System.setProperty(Constants.SERVER_CONTEXT_PATH, config.getContextPath());
        boolean isHttpsOnly = config.isHttps() && !config.isHttp();
        System.setProperty(Constants.HTTPS_ONLY,
                           System.getProperty(Constants.HTTPS_ONLY, "" + isHttpsOnly));
        System.setProperty(Constants.SERVER_WEBSOCKET_URL, buildWebsocketUrl(config));
        if (config.getServerId() != null) {
            System.setProperty(Constants.WEBSWING_SERVER_ID, config.getServerId());
        }

        if (config.getConfigFile() != null) {
            File configFile = ConfigFileResolver.resolveExplicit(config.getConfigFile());
            if (configFile.exists()) {
                System.setProperty(Constants.CONFIG_FILE_PATH, configFile.toURI().toString());
            } else {
                AppLogger.error("Webswing configuration file " + config.getConfigFile()
                                        + " not found. Using default location.");
            }
        }
        if (config.getPropertiesFile() != null) {
            File propFile = new File(config.getPropertiesFile());
            if (propFile.exists()) {
                System.setProperty(Constants.PROPERTIES_FILE_PATH, propFile.toURI().toString());
            } else {
                AppLogger.error("Webswing properties file " + config.getPropertiesFile()
                                        + " not found. Using default location.");
            }
        }

        // -------- Thread pool --------
        QueuedThreadPool threadPool = new QueuedThreadPool(MAX_THREADS, MIN_THREADS);
        threadPool.setName("jetty");
        threadPool.setIdleTimeout(THREAD_IDLE_TIMEOUT_MS);
        threadPool.setDetailedDump(false);

        server = new Server(threadPool);
        server.setStopAtShutdown(true);
        server.setStopTimeout(STOP_TIMEOUT_MS);

        int cpus = Runtime.getRuntime().availableProcessors();
        int acceptors = Math.max(2, cpus / 4);
        int selectors = Math.max(2, cpus / 2);

        List<Connector> connectors = new ArrayList<Connector>();

        // -------- Plain HTTP connector --------
        if (config.isHttp()) {
            HttpConfiguration http_config = baseHttpConfiguration();
            if (config.isHttps()) {
                http_config.setSecurePort(Integer.parseInt(config.getHttpsPort()));
            }
            ServerConnector http = newHardenedConnector(server, acceptors, selectors,
                                                        new HttpConnectionFactory(http_config));
            http.setPort(Integer.parseInt(config.getHttpPort()));
            http.setHost(config.getHost());
            http.setIdleTimeout(HTTP_IDLE_TIMEOUT_MS);
            http.setAcceptQueueSize(ACCEPT_QUEUE_SIZE);
            http.setShutdownIdleTimeout(5_000);
            http.setReuseAddress(true);
            connectors.add(http);
        }

        // -------- HTTPS connector: HTTP/1.1 + HTTP/2 over TCP --------
        if (config.isHttps()) {
            if (StringUtil.isBlank(config.getKeystore())) {
                AppLogger.error(
                        "SSL configuration is invalid. Please specify the location of the keystore file.");
            } else {
                File keyStoreFile = config.resolveConfigFile(config.getKeystore());
                // Truststore is optional: without one, the JDK default (cacerts) is used.
                File trustStoreFile = StringUtil.isBlank(config.getTruststore())
                                      ? null
                                      : config.resolveConfigFile(config.getTruststore());
                if (!keyStoreFile.exists()) {
                    AppLogger.error("SSL configuration is invalid. Keystore file "
                                            + keyStoreFile.getAbsolutePath() + " does not exist.");
                } else if (trustStoreFile != null && !trustStoreFile.exists()) {
                    AppLogger.error("SSL configuration is invalid. Truststore file "
                                            + trustStoreFile.getAbsolutePath() + " does not exist.");
                } else {
                    // SSLContext of the JDK's own TLS stack (SunJSSE) — used by H1+H2 over TCP.
                    // It honours the JDK crypto policy (java.security / suramadu-crypto.sh) and,
                    // from JDK 27 on, negotiates the hybrid post-quantum key exchange
                    // X25519MLKEM768 by default (JEP 527).
                    char[] keyStorePassword = resolvePassword(config.getKeystorePassword());
                    KeyStore ks = loadKeyStore(keyStoreFile, keyStorePassword);

                    KeyStore ts = null;
                    if (trustStoreFile != null) {
                        ts = loadKeyStore(trustStoreFile, resolvePassword(config.getTruststorePassword()));
                    } else if (config.isClientAuthEnabled()) {
                        AppLogger.warn("Client authentication is enabled but no truststore is configured; "
                                               + "client certificates will be validated against the JDK default cacerts.");
                    }

                    KeyManagerFactory kmf =
                            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                    kmf.init(ks, keyStorePassword);

                    TrustManagerFactory tmf =
                            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                    tmf.init(ts); // null -> JDK default cacerts

                    // "TLSv1.3" names the highest version; the context still accepts TLS 1.2
                    // clients. The protocol set itself is pinned below via setIncludeProtocols.
                    SSLContext sslContext = SSLContext.getInstance("TLSv1.3");
                    sslContext.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);

                    // TLS session resumption — when a connection
                    // IS killed, reconnect is a 1-RTT abbreviated handshake instead of full.
                    SSLSessionContext serverSessionContext = sslContext.getServerSessionContext();
                    if (serverSessionContext != null) {
                        serverSessionContext.setSessionCacheSize(TLS_SESSION_CACHE_SIZE);
                        serverSessionContext.setSessionTimeout(TLS_SESSION_TIMEOUT_SEC);
                    }

                    SslContextFactory.Server sslContextFactory = new SslContextFactory.Server();
                    sslContextFactory.setSslContext(sslContext);
                    sslContextFactory.setSniRequired(false);
                    sslContextFactory.setNeedClientAuth(config.isClientAuthEnabled());
                    // TLS 1.2 renegotiation is not needed (TLS 1.3 has none) and is a DoS vector
                    sslContextFactory.setRenegotiationAllowed(false);
                    // TLS 1.2 and 1.3 only, independent of the JDK version and crypto policy
                    sslContextFactory.setIncludeProtocols("TLSv1.3", "TLSv1.2");

                    HttpConfiguration https_config = baseHttpConfiguration();

                    SecureRequestCustomizer src = new SecureRequestCustomizer();
                    /* SNI (Server Name Indication) is a TLS extension where the browser sends
                     * the hostname during the handshake. Jetty 12 checks it against the
                     * certificate by default; disabled so installations reached by IP address
                     * or an alias name not in the certificate keep working. */
                    src.setSniHostCheck(false);
                    https_config.addCustomizer(src);

                    // -------- TCP connector: HTTP/1.1 + HTTP/2 via ALPN --------
                    HttpConnectionFactory http11 = new HttpConnectionFactory(https_config);

                    HTTP2ServerConnectionFactory h2 = new HTTP2ServerConnectionFactory(https_config);
                    h2.setStreamIdleTimeout(H2_STREAM_IDLE_TIMEOUT_MS);
                    h2.setMaxConcurrentStreams(256);
                    h2.setInitialSessionRecvWindow(8 * 1024 * 1024);
                    h2.setInitialStreamRecvWindow(2 * 1024 * 1024);

                    ALPNServerConnectionFactory alpn = new ALPNServerConnectionFactory();
                    alpn.setDefaultProtocol(http11.getProtocol());

                    SslConnectionFactory sslConnectionFactory =
                            new SslConnectionFactory(sslContextFactory, alpn.getProtocol());

                    ServerConnector https = newHardenedConnector(server, acceptors, selectors,
                                                                 sslConnectionFactory, alpn, h2, http11);
                    https.setPort(Integer.parseInt(config.getHttpsPort()));
                    https.setHost(config.getHost());
                    https.setIdleTimeout(HTTP_IDLE_TIMEOUT_MS);
                    https.setAcceptQueueSize(ACCEPT_QUEUE_SIZE);
                    https.setShutdownIdleTimeout(5_000);
                    https.setReuseAddress(true);
                    connectors.add(https);
                }
            }
        }

        server.setConnectors(connectors.toArray(new Connector[0]));

        // -------- Low-resource monitor --------
        // Under FD/thread/connection pressure, shorten idle timeouts so misbehaving
        // clients are reaped quickly to free capacity for healthy ones.
        LowResourceMonitor lowResources = new LowResourceMonitor(server);
        lowResources.setPeriod(2_000);
        lowResources.setLowResourcesIdleTimeout(30_000);
        lowResources.setMonitorThreads(true);
        lowResources.setMaxMemory(0);
        // 12.x: setMaxConnections was removed and replaced with a pluggable
        // LowResourceCheck strategy. Add the connection-count check additively
        // so we don't clobber any default checks Jetty installs.
        java.util.Set<LowResourceMonitor.LowResourceCheck> checks =
                new java.util.HashSet<>(lowResources.getLowResourceChecks());
        checks.add(lowResources.new MaxConnectionsLowResourceCheck(20_000));
        lowResources.setLowResourceChecks(checks);
        server.addBean(lowResources);

        WebAppContext webapp = new WebAppContext();
        webapp.setContextPath(System.getProperty(Constants.SERVER_CONTEXT_PATH, "/"));
        webapp.setWar(System.getProperty(Constants.WAR_FILE_LOCATION));
        webapp.setTempDirectory(new File(URI.create(System.getProperty(Constants.TEMP_DIR_PATH))));
        webapp.setPersistTempDirectory(true);

        // -------- WebSocket idle hint --------
        // For jetty-ee8-websocket-javax-server. May or may not be honored depending
        // on Webswing version — if WS sessions still drop after 30–60s, the timeout
        // is being set inside the WAR's ServerEndpointConfig and you'll need to
        // patch it there (javax.websocket Session.setMaxIdleTimeout, 0 = no limit).
        webapp.setAttribute("org.eclipse.jetty.ee8.websocket.javax.maxIdleTime", HTTP_IDLE_TIMEOUT_MS);

        // Registered by name instead of scanning the WAR for @ServerEndpoint: this spares the
        // annotation scanner and its libraries. The classes live in the WAR's class loader.
        JavaxWebSocketServletContainerInitializer.configure(webapp, (context, container) -> {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            for (String endpoint : WEBSOCKET_ENDPOINTS) {
                try {
                    container.addEndpoint(loader.loadClass(WEBSOCKET_PACKAGE + endpoint));
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException("WebSocket endpoint not found: " + endpoint, e);
                }
            }
        });

        CompressionHandler compressionHandler = new CompressionHandler();
        compressionHandler.setHandler(webapp);

        server.setHandler(compressionHandler);

        // Hide server version in error pages (pen test requirement)
        ErrorHandler errorHandler = new ErrorHandler();
        errorHandler.setShowStacks(false);
        errorHandler.setShowMessageInTitle(false);
        server.setErrorHandler(errorHandler);

        try {
            server.start();
            server.join();
        } catch (Exception e) {
            AppLogger.error("Webswing Server initialization failed. Stopping the server.", e);
            server.stop();
        }
        server = null;
    }

    /**
     * Loads a key or trust store, auto-detecting its format (JKS, PKCS12 incl. .p12/.pfx, JCEKS)
     * from the file content rather than the extension. Existing JKS stores keep working.
     */
    private static KeyStore loadKeyStore(File file, char[] password) throws Exception {
        try {
            return KeyStore.getInstance(file, password);
        } catch (KeyStoreException e) {
            throw new KeyStoreException("Unrecognised keystore format: " + file.getAbsolutePath()
                                                + " (supported: JKS, PKCS12, JCEKS)", e);
        }
    }

    /**
     * Resolves a configured store password: plain text or Jetty "OBF:..." (reversible).
     * "CRYPT:" and "MD5:" are one-way hashes and cannot open a keystore, so they are rejected.
     */
    private static char[] resolvePassword(String value) {
        if (value == null) {
            return null;
        }
        if (value.startsWith("CRYPT:") || value.startsWith("MD5:")) {
            throw new IllegalArgumentException("Keystore/truststore passwords must be plain text or "
                                                       + "OBF:...; CRYPT:/MD5: are one-way hashes and cannot be used to open a keystore.");
        }
        return new Password(value).toString().toCharArray();
    }

    /** Common HttpConfiguration for both http and https connectors. */
    private static HttpConfiguration baseHttpConfiguration() {
        HttpConfiguration cfg = new HttpConfiguration();
        cfg.setSendServerVersion(false);
        cfg.setRequestHeaderSize(Integer.getInteger(Constants.JETTY_REQUEST_HEADER_SIZE,
                                                    Constants.JETTY_REQUEST_HEADER_SIZE_DEFAULT));
        cfg.setResponseHeaderSize(Integer.getInteger(Constants.JETTY_REQUEST_HEADER_SIZE,
                                                     Constants.JETTY_REQUEST_HEADER_SIZE_DEFAULT));
        cfg.setIdleTimeout(HTTP_IDLE_TIMEOUT_MS);
        // Larger output buffers help slow consumers — server can flush more in one
        // shot rather than blocking per-write.
        cfg.setOutputBufferSize(64 * 1024);
        cfg.setOutputAggregationSize(32 * 1024);
        return cfg;
    }

    /**
     * ServerConnector that enables SO_KEEPALIVE plus Linux/macOS-specific TCP keepalive timing on
     * every accepted socket. Most important change for surviving Netskope/middlebox idle reaping.
     *
     * <p>
     * Complements (does not replace) host-level tuning. On the server:
     *
     * <pre>
     *   # /etc/sysctl.d/99-suramadu-vpn.conf
     *   net.ipv4.tcp_keepalive_time   = 45
     *   net.ipv4.tcp_keepalive_intvl  = 15
     *   net.ipv4.tcp_keepalive_probes = 9
     *   net.ipv4.tcp_user_timeout     = 300000   # 5 min
     *   net.core.somaxconn            = 4096
     *   net.ipv4.tcp_fin_timeout      = 30
     *   net.ipv4.tcp_tw_reuse         = 1
     * </pre>
     */
    private static ServerConnector newHardenedConnector(Server server, int acceptors, int selectors,
                                                        ConnectionFactory... factories) {
        return new ServerConnector(server, null, null, null, acceptors, selectors, factories) {
            @Override
            protected void configure(Socket socket) {
                super.configure(socket);
                // SO_KEEPALIVE — portable, enables kernel keepalive on this socket
                try {
                    socket.setKeepAlive(true);
                } catch (SocketException ignored) {
                }
                // Disable Nagle — for an interactive Webswing session, latency on
                // small frames matters more than throughput. (Jetty also sets this
                // by default via setAcceptedTcpNoDelay; harmless to set again.)
                try {
                    socket.setTcpNoDelay(true);
                } catch (SocketException ignored) {
                }
                // Per-socket keepalive timing — Linux/macOS only, via the underlying
                // SocketChannel and jdk.net.ExtendedSocketOptions. On Windows or
                // older JDKs these throw UnsupportedOperationException; system-wide
                // sysctl values then apply.
                SocketChannel sc = socket.getChannel();
                if (sc != null) {
                    try {
                        sc.setOption(jdk.net.ExtendedSocketOptions.TCP_KEEPIDLE, TCP_KEEPIDLE_SEC);
                    } catch (Exception ignored) {
                    }
                    try {
                        sc.setOption(jdk.net.ExtendedSocketOptions.TCP_KEEPINTERVAL, TCP_KEEPINTVL_SEC);
                    } catch (Exception ignored) {
                    }
                    try {
                        sc.setOption(jdk.net.ExtendedSocketOptions.TCP_KEEPCOUNT, TCP_KEEPCOUNT);
                    } catch (Exception ignored) {
                    }
                }
            }
        };
    }

    private static String buildWebsocketUrl(Configuration config) {
        boolean isHttpsOnly = config.isHttps() && !config.isHttp();
        String host = config.getHost();
        if ("0.0.0.0".equals(host)) {
            host = "127.0.0.1";
        }
        return (isHttpsOnly ? "wss://" : "ws://") + host + getPortString(config)
                       + config.getContextPath();
    }

    private static String getPortString(Configuration config) {
        boolean isHttpsOnly = config.isHttps() && !config.isHttp();
        String port = isHttpsOnly ? config.getHttpsPort() : config.getHttpPort();
        return StringUtil.isBlank(port) ? "" : ":" + port;
    }

    public static void stopServer() {
        if (server != null) {
            try {
                server.stop();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }
}