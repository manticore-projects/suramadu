package org.webswing.util;

import org.webswing.Constants;
import org.webswing.classloader.SwingClassLoaderFactory;
import org.webswing.ext.services.ImageService;
import org.webswing.ext.services.PdfService;
import org.webswing.ext.services.SwingClassLoaderFactoryService;
import org.webswing.services.impl.*;
import org.webswing.toolkit.util.Services;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class ClassLoaderUtil {

  private static ClassLoader serviceClassLoader;

  /**
   * Called from main.Main using reflection to initialize services in isolated classloader.
   */
  public static void initializeServices() {
    serviceClassLoader = Thread.currentThread().getContextClassLoader();

    initSystemProperties();

    ImageService imageService = ImageServiceImpl.getInstance();
    SwingClassLoaderFactoryService classloaderService = SwingClassLoaderFactory.getInstance();
    DirectDrawServiceImpl directDrawServiceImpl = DirectDrawServiceImpl.getInstance();
    ServerConnectionServiceImpl serverService = ServerConnectionServiceImpl.getInstance();
    DataStoreServiceImpl dataStoreService = DataStoreServiceImpl.getInstance();
    JsLinkServiceImpl jsLinkService = JsLinkServiceImpl.getInstance();

    PdfService pdfService = null;

    Services.initialize(imageService, pdfService, serverService, dataStoreService,
        classloaderService, directDrawServiceImpl, jsLinkService);
    // start jms connection to server
    serverService.initialize();
  }

  public static ClassLoader getServiceClassLoader() {
    return serviceClassLoader;
  }

  private static void initSystemProperties() {
    // connection secret comes as base64, it needs to be deserialized first, then it is used in
    // JwtUtil
    String connectionSecretSerialized = System.getProperty(Constants.WEBSWING_CONNECTION_SECRET);
    String connectionSecretDeserialized = new String(
        Base64.getDecoder().decode(connectionSecretSerialized.getBytes(StandardCharsets.UTF_8)),
        StandardCharsets.UTF_8);
    System.setProperty(Constants.WEBSWING_CONNECTION_SECRET, connectionSecretDeserialized);
  }

  private ClassLoaderUtil() {}

}
