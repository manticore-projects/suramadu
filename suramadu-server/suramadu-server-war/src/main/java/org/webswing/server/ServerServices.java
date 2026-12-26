package org.webswing.server;

import org.webswing.server.api.GlobalUrlHandler;
import org.webswing.server.api.services.application.AppPathHandlerFactory;
import org.webswing.server.api.services.application.impl.AppPathHandlerFactoryImpl;
import org.webswing.server.api.services.config.impl.DefaultConfigurationServiceImpl;
import org.webswing.server.api.services.files.impl.FileTransferHandlerFactoryImpl;
import org.webswing.server.api.services.resources.ResourceHandlerFactory;
import org.webswing.server.api.services.resources.impl.DefaultResourceHandlerFactoryImpl;
import org.webswing.server.api.services.rest.RestHandlerFactory;
import org.webswing.server.api.services.rest.impl.RestHandlerFactoryImpl;
import org.webswing.server.api.services.security.login.LoginHandlerFactory;
import org.webswing.server.api.services.security.login.impl.LoginHandlerFactoryImpl;
import org.webswing.server.api.services.security.modules.SecurityModuleFactory;
import org.webswing.server.api.services.security.modules.impl.DefaultSecurityModuleFactoryImpl;
import org.webswing.server.api.services.sessionpool.SessionPoolHolderService;
import org.webswing.server.api.services.sessionpool.impl.SessionPoolHolderServiceImpl;
import org.webswing.server.api.services.startup.StartupService;
import org.webswing.server.api.services.startup.impl.DefaultStartupServiceImpl;
import org.webswing.server.api.services.stat.impl.DefaultStatisticsLoggerServiceImpl;
import org.webswing.server.api.services.swinginstance.holder.impl.DefaultSwingInstanceHolderFactoryImpl;
import org.webswing.server.api.services.swinginstance.impl.SwingInstanceFactoryImpl;
import org.webswing.server.api.services.websocket.impl.DefaultWebSocketServiceImpl;
import org.webswing.server.api.services.websocket.util.WebSocketEndpointFactory;
import org.webswing.server.common.extension.ExtensionClassLoader;
import org.webswing.server.common.service.security.SecurityManagerService;
import org.webswing.server.common.service.security.impl.SecurityManagerServiceImpl;
import org.webswing.server.model.exception.WsInitException;
import org.webswing.server.services.sessionpool.impl.LocalSessionPoolConnector;

import javax.servlet.ServletContext;
import java.util.List;

/**
 * Creates the services of the server and connects them with each other. This is the only place
 * which knows the implementations; every service gets what it needs through its constructor.
 */
class ServerServices {

  final StartupService startup;
  final SecurityManagerService securityManager;
  final GlobalUrlHandler globalHandler;
  final SessionPoolHolderService sessionPoolHolder;

  ServerServices(ServletContext servletContext) {
    DefaultWebSocketServiceImpl webSocket = new DefaultWebSocketServiceImpl();
    DefaultConfigurationServiceImpl configuration =
        new DefaultConfigurationServiceImpl(new ExtensionClassLoader());
    SessionPoolHolderServiceImpl sessionPools = new SessionPoolHolderServiceImpl(webSocket);

    LoginHandlerFactory logins = new LoginHandlerFactoryImpl(webSocket);
    ResourceHandlerFactory resources = new DefaultResourceHandlerFactoryImpl();
    RestHandlerFactory rest = new RestHandlerFactoryImpl();
    SecurityModuleFactory securityModules = new DefaultSecurityModuleFactoryImpl();
    AppPathHandlerFactory applications =
        new AppPathHandlerFactoryImpl(webSocket, new FileTransferHandlerFactoryImpl(), logins,
            resources, securityModules, configuration, sessionPools, rest);

    globalHandler = new GlobalUrlHandler(configuration, applications, resources, securityModules,
        logins, servletContext, rest, sessionPools);
    sessionPools.setGlobalHandler(globalHandler);
    sessionPoolHolder = sessionPools;

    // started in this order
    startup = new DefaultStartupServiceImpl(List.of(webSocket, configuration, sessionPools));
    securityManager = new SecurityManagerServiceImpl();

    WebSocketEndpointFactory.init(webSocket, sessionPools);
  }

  /** Creates and starts the session pool which runs inside this server. */
  LocalSessionPoolConnector startLocalSessionPool() throws WsInitException {
    return new LocalSessionPoolConnector(new SwingInstanceFactoryImpl(sessionPoolHolder),
        new DefaultSwingInstanceHolderFactoryImpl(), new DefaultStatisticsLoggerServiceImpl(),
        sessionPoolHolder);
  }
}
