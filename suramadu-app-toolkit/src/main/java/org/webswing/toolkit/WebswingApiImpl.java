package org.webswing.toolkit;

import org.webswing.Constants;
import org.webswing.component.HtmlPanelImpl;
import org.webswing.dispatch.PaintDispatcher;
import org.webswing.model.Msg;
import org.webswing.model.SyncObjectResponse;
import org.webswing.model.app.in.ApiEventMsgIn;
import org.webswing.model.app.in.ApiEventMsgIn.ApiEventType;
import org.webswing.model.app.out.ApiCallMsgOut;
import org.webswing.model.app.out.ApiCallMsgOut.ApiMethod;
import org.webswing.model.app.out.AppToServerFrameMsgOut;
import org.webswing.model.appframe.in.ActionEventMsgIn;
import org.webswing.model.appframe.in.ActionEventMsgIn.ActionEventType;
import org.webswing.model.common.in.ConnectionHandshakeMsgIn;
import org.webswing.toolkit.api.WebswingApi;
import org.webswing.toolkit.api.WebswingApiException;
import org.webswing.toolkit.api.action.WebActionEvent;
import org.webswing.toolkit.api.action.WebActionListener;
import org.webswing.toolkit.api.action.WebWindow;
import org.webswing.toolkit.api.clipboard.BrowserTransferable;
import org.webswing.toolkit.api.clipboard.PasteRequestContext;
import org.webswing.toolkit.api.clipboard.WebswingClipboardData;
import org.webswing.toolkit.api.component.Dockable;
import org.webswing.toolkit.api.component.HtmlPanel;
import org.webswing.toolkit.api.lifecycle.OnBeforeShutdownEvent;
import org.webswing.toolkit.api.lifecycle.ShutdownReason;
import org.webswing.toolkit.api.lifecycle.WebswingShutdownListener;
import org.webswing.toolkit.api.security.UserEvent;
import org.webswing.toolkit.api.security.WebswingUser;
import org.webswing.toolkit.api.security.WebswingUserListener;
import org.webswing.toolkit.api.url.WebswingUrlState;
import org.webswing.toolkit.api.url.WebswingUrlStateChangeEvent;
import org.webswing.toolkit.api.url.WebswingUrlStateChangeListener;
import org.webswing.toolkit.util.Services;
import org.webswing.toolkit.util.Util;
import org.webswing.util.AppLogger;
import org.webswing.util.GitRepositoryState;
import org.webswing.util.NamedThreadFactory;

import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import java.awt.Container;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.Transferable;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.io.Serializable;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class WebswingApiImpl implements WebswingApi {
  private final List<WebswingShutdownListener> shutdownListeners =
      Collections.synchronizedList(new ArrayList<WebswingShutdownListener>());
  private final List<WebswingUserListener> userConnectionListeners =
      Collections.synchronizedList(new ArrayList<WebswingUserListener>());
  private final List<WebswingUrlStateChangeListener> urlStateChangeListeners =
      Collections.synchronizedList(new ArrayList<WebswingUrlStateChangeListener>());
  private final List<WebActionListener> browserActionListeners =
      Collections.synchronizedList(new ArrayList<WebActionListener>());
  private final ExecutorService apiProcessor =
      Executors.newSingleThreadExecutor(NamedThreadFactory.getInstance("Webswing API Processor"));
  private WebswingUser primaryUser;
  private WebswingUser mirrorUser;
  private WebswingUrlState state =
      parseState(System.getProperty(Constants.SWING_START_SYS_PROP_INITIAL_URL));

  /** Runtime host-property overlay; falls back to System properties. Never holds null values. */
  private final Map<String, String> propertyOverrides = new ConcurrentHashMap<>();
  private final List<PrefixListener> propertyListeners = new CopyOnWriteArrayList<>();

  private record PrefixListener(String prefix, PropertyChangeListener listener) {}

  @Override
  public WebswingUser getPrimaryUser() {
    return primaryUser;
  }

  @Override
  public WebswingUser getMirrorViewUser() {
    return mirrorUser;
  }

  @Override
  public Boolean primaryUserHasRole(String role) throws WebswingApiException {
    try {
      String result = apiCall(ApiMethod.HasRole, role);
      if (result == null) {
        throw new WebswingApiException("No result from api call!");
      }

      return Boolean.parseBoolean(result);
    } catch (WebswingApiException e) {
      AppLogger.error("Failed to resolve role assignemnt.", e);
      throw e;
    }
  }

  @Override
  public Boolean primaryUserIsPermitted(String permission) throws WebswingApiException {
    try {
      String result = apiCall(ApiMethod.IsPermitted, permission);
      if (result == null) {
        throw new WebswingApiException("No result from api call!");
      }

      return Boolean.parseBoolean(result);
    } catch (WebswingApiException e) {
      AppLogger.error("Failed to resolve role assignemnt.", e);
      throw e;
    }
  }

  public void addUserConnectionListener(WebswingUserListener listener) {
    if (listener != null) {
      userConnectionListeners.add(listener);
    }
  }

  public void removeUserConnectionListener(WebswingUserListener listener) {
    if (listener != null) {
      userConnectionListeners.remove(listener);
    }
  }

  @Override
  public void notifyShutdown(int forceKillTimeout) {
    Util.getWebToolkit().getPaintDispatcher().notifyApplicationExiting(forceKillTimeout, null,
        "Shutdown requested by the application through the Webswing API.");
  }

  @Override
  public void addShutdownListener(WebswingShutdownListener listener) {
    if (listener != null) {
      shutdownListeners.add(listener);
    }
  }

  @Override
  public void removeShutdownListener(WebswingShutdownListener listener) {
    if (listener != null) {
      shutdownListeners.remove(listener);
    }
  }

  private String apiCall(ApiMethod m, String... args) throws WebswingApiException {
    AppToServerFrameMsgOut msgOut = new AppToServerFrameMsgOut();
    ApiCallMsgOut msg = new ApiCallMsgOut();
    msg.setMethod(m);
    msg.setArgs(Arrays.asList(args));
    msgOut.setApiCall(msg);
    try {
      SyncObjectResponse resultFrame =
          Services.getConnectionService().sendObjectSync(msgOut, null, msg.getCorrelationId());
      if (resultFrame.getMsgIn() != null && resultFrame.getMsgIn().getApiCallResult() != null) {
        return resultFrame.getMsgIn().getApiCallResult().getResult();
      }
    } catch (Exception e) {
      throw new WebswingApiException("API call failed.", e);
    }
    return null;
  }

  void processEvent(final Msg msg) {
    if (msg instanceof ConnectionHandshakeMsgIn event) {
      WebswingUrlState state = parseState(event.getUrl());
      if (this.state == null || !this.state.equals(state)) {
        WebswingUrlState oldState = this.state;
        this.state = state;
        final WebswingUrlStateChangeEvent stateChangeEvent =
            createEvent(event.getUrl(), state, oldState);
        apiProcessor.submit(new Runnable() {
          @Override
          public void run() {
            synchronized (urlStateChangeListeners) {
              try {
                WebswingApiImpl.this.fireUrlChangeListener(stateChangeEvent);
              } catch (Exception e) {
                AppLogger.error("Processing URL change api event failed.", e);
              }
            }
          }
        });
      }
    } else if (msg instanceof ApiEventMsgIn event) {
      apiProcessor.submit(new Runnable() {
        @Override
        public void run() {
          synchronized (userConnectionListeners) {
            try {
              UserEvent e = new UserEvent(new WebswingUserInfo(event.getUserId(), event.getArgs()));
              switch (event.getEvent()) {
                case UserConnected:
                  primaryUser = e.getUser();
                  break;
                case UserDisconnected:
                  primaryUser = null;
                  break;
                case MirrorViewConnected:
                  mirrorUser = e.getUser();
                  break;
                case MirrorViewDisconnected:
                  mirrorUser = null;
                  break;
                default:
                  break;
              }
              WebswingApiImpl.this.fireUserListener(event.getEvent(), e);
            } catch (Exception e) {
              AppLogger.error("Processing User api event failed.", e);
            }
          }
        }
      });
    } else if (msg instanceof ActionEventMsgIn shot
        && SCREENSHOT_ACTION.equals(shot.getActionName())) {
      // reserved browser request (screenshot hotkey); never reaches application listeners
      sendScreenshot(null, "owners".equals(shot.getData()), true);
    } else if (msg instanceof ActionEventMsgIn action) {
      if (action != null) {
        apiProcessor.submit(() -> {
          if (action.getWindowId() != null) {
            Window w = Util.findWindowById(action.getWindowId());
            HtmlPanel hp = Util.findHtmlPanelById(action.getWindowId());

            if (w != null && w instanceof WebWindow window) {
              if (action.getEventType() == ActionEventType.init) {
                window.handleWindowInitialized();
              } else {
                window.handleWebActionEvent(new WebActionEvent(action.getActionName(),
                    action.getData(), action.getBinaryData()));
              }
            } else if (hp != null) {
              if (action.getEventType() == ActionEventType.init) {
                hp.handleWindowInitialized();
              } else {
                hp.handleWebActionEvent(new WebActionEvent(action.getActionName(), action.getData(),
                    action.getBinaryData()));
              }
            } else if (action.getEventType() != ActionEventType.init) {
              // fire the general listeners
              // don't fire for init event type
              fireBrowserActionListener(new WebActionEvent(action.getActionName(), action.getData(),
                  action.getBinaryData()));
            }
          } else {
            fireBrowserActionListener(new WebActionEvent(action.getActionName(), action.getData(),
                action.getBinaryData()));
          }
        });
      }
    }
  }

  private static WebswingUrlState parseState(String url) {
    if (url.contains("#")) {
      String hash = url.substring(url.indexOf("#") + 1);
      try {
        if (hash.contains("&")) {
          List<String> params = Arrays.asList(hash.split("&"));
          Iterator<String> i = params.iterator();
          String path = URLDecoder.decode(i.next(), "UTF-8");
          Map<String, String> parameters = new LinkedHashMap<String, String>();
          for (; i.hasNext();) {
            String param = i.next();
            String key = URLDecoder.decode(param, "UTF-8");
            String value = null;
            if (param.contains("=")) {
              int eq = param.indexOf("=");
              key = URLDecoder.decode(param.substring(0, eq), "UTF-8");
              value = URLDecoder.decode(param.substring(eq + 1), "UTF-8");
            }
            parameters.put(key, value);
          }
          return new WebswingUrlState(path, parameters);
        } else {
          String path = URLDecoder.decode(hash, "UTF-8");
          return new WebswingUrlState(path);
        }
      } catch (UnsupportedEncodingException e) {
        AppLogger.error("Failed to decode url", e);
      }
    }
    return new WebswingUrlState();
  }

  private WebswingUrlStateChangeEvent createEvent(String url, WebswingUrlState state,
      WebswingUrlState oldState) {
    return new WebswingUrlStateChangeEventImpl(url, new WebswingUrlState(state), oldState);
  }

  void fireShutdownListeners() {
    synchronized (shutdownListeners) {
      if (shutdownListeners.size() == 0) {
        AppLogger.info("No shutdown listener found. Using default shutdown procedure.");
        Util.getWebToolkit().defaultShutdownProcedure();
      } else {
        for (WebswingShutdownListener l : shutdownListeners) {
          try {
            l.onShutdown();
          } catch (Exception e) {
            AppLogger.error("Shutdown Listener failed.", e);
          }
        }
      }
    }
  }

  int fireBeforeShutdownListeners(ShutdownReason reason) {
    synchronized (shutdownListeners) {
      int maxDelay = 0;
      for (WebswingShutdownListener l : shutdownListeners) {
        try {
          maxDelay = Math.max(l.onBeforeShutdown(new OnBeforeShutdownEvent(reason)), maxDelay);
        } catch (Exception e) {
          AppLogger.error("Before Shutdown Listener failed.", e);
        }
      }
      return maxDelay;
    }
  }

  private void fireUserListener(ApiEventType type, UserEvent event) {
    synchronized (userConnectionListeners) {
      for (WebswingUserListener l : userConnectionListeners) {
        try {
          switch (type) {
            case UserConnected:
              l.onPrimaryUserConnected(event);
              break;
            case UserDisconnected:
              l.onPrimaryUserDisconnected(event);
              break;
            case MirrorViewConnected:
              l.onMirrorViewConnected(event);
              break;
            case MirrorViewDisconnected:
              l.onMirrorViewDisconnected(event);
              break;
            default:
              break;
          }
        } catch (Exception e) {
          AppLogger.error("User Listener failed.", e);
        }
      }
    }
  }

  private void fireUrlChangeListener(WebswingUrlStateChangeEvent event) {
    synchronized (urlStateChangeListeners) {
      for (WebswingUrlStateChangeListener l : urlStateChangeListeners) {
        try {
          l.onUrlStateChange(event);
        } catch (Exception e) {
          AppLogger.error("Url change Listener failed.", e);
        }
      }
    }
  }

  private void fireBrowserActionListener(WebActionEvent actionEvent) {
    synchronized (browserActionListeners) {
      for (WebActionListener l : browserActionListeners) {
        try {
          l.actionPerformed(actionEvent);
        } catch (Exception e) {
          AppLogger.error("Browser action listener failed.", e);
        }
      }
    }
  }

  @Override
  public String getWebswingVersion() {
    return GitRepositoryState.getInstance().getDescribe();
  }

  @Override
  public void setUrlState(WebswingUrlState state) {
    this.setUrlState(state, false);
  }

  @Override
  public void setUrlState(WebswingUrlState state, boolean fireChangeEvent) {
    if (state == null) {
      state = new WebswingUrlState();
    }
    String url = "#";
    try {
      if (state.getPath() != null) {
        url += URLEncoder.encode(state.getPath(), "UTF-8");
      }
      if (state.getParameters() != null && state.getParameters().size() > 0) {

        for (String key : state.getParameters().keySet()) {
          url += "&" + URLEncoder.encode(key, "UTF-8");

          String value = state.getParameters().get(key);
          if (value != null) {
            url += "=" + URLEncoder.encode(value, "UTF-8");
          }
        }
      }
    } catch (UnsupportedEncodingException e) {
      AppLogger.error("Failed to encode URL state.", e);
    }
    if (!fireChangeEvent) {
      this.state = state;
    }
    Util.getWebToolkit().getPaintDispatcher().notifyUrlRedirect(url);
  }

  @Override
  public WebswingUrlState getUrlState() {
    return state == null ? null : new WebswingUrlState(state);
  }

  @Override
  public void addUrlStateChangeListener(WebswingUrlStateChangeListener listener) {
    if (listener != null) {
      urlStateChangeListeners.add(listener);
    }
  }

  @Override
  public void resetInactivityTimeout() {
    Util.getWebToolkit().getSessionWatchdog().resetInactivityTimers();
  }

  @Override
  public void removeUrlStateChangeListener(WebswingUrlStateChangeListener listener) {
    if (listener != null) {
      urlStateChangeListeners.remove(listener);
    }
  }

  @Override
  public BrowserTransferable getBrowserClipboard() {
    Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
    if (clipboard instanceof WebClipboard webClipboard) {
      return webClipboard.getBrowserClipboard();
    }
    return null;
  }

  @Override
  public BrowserTransferable getBrowserClipboard(PasteRequestContext ctx) {
    WebClipboard webclipboard = Util.getWebToolkit().getWebswingClipboard();
    return webclipboard.requestClipboard(ctx);
  }

  @Override
  public void sendClipboard(WebswingClipboardData content) {
    if (content != null) {
      PaintDispatcher paintDispatcher = Util.getWebToolkit().getPaintDispatcher();
      if (paintDispatcher != null) {
        paintDispatcher.notifyCopyEvent(content);
      }
    }
  }

  @Override
  public void sendClipboard() {
    Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
    Transferable transferable = clipboard.getContents(null);
    WebswingClipboardData content = WebClipboard.toWebswingClipboardData(transferable);
    if (content != null) {
      PaintDispatcher paintDispatcher = Util.getWebToolkit().getPaintDispatcher();
      if (paintDispatcher != null) {
        paintDispatcher.notifyCopyEvent(content);
      }
    }
  }

  @Override
  public void addBrowserActionListener(WebActionListener listener) {
    if (listener != null) {
      browserActionListeners.add(listener);
    }
  }

  @Override
  public void removeBrowserActionListener(WebActionListener listener) {
    if (listener != null) {
      browserActionListeners.remove(listener);
    }
  }

  @Override
  public void sendActionEvent(String actionName, String data, byte[] binaryData) {
    sendActionEvent((String) null, actionName, data, binaryData);
  }

  @Override
  public void sendActionEvent(WebWindow webWindow, String actionName, String data,
      byte[] binaryData) {
    if (webWindow == null || !(webWindow instanceof Window || webWindow instanceof HtmlPanel)) {
      sendActionEvent(actionName, data, binaryData);
      return;
    }

    String windowId = null;
    if (webWindow instanceof HtmlPanel) {
      windowId = System.identityHashCode(webWindow) + "";
    }
    if (webWindow instanceof Window) {
      windowId = ((WebWindowPeer) WebToolkit.targetToPeer(webWindow)).getGuid();
    }

    if (windowId == null) {
      sendActionEvent(actionName, data, binaryData);
      return;
    }

    sendActionEvent(windowId, actionName, data, binaryData);
  }

  private void sendActionEvent(String windowId, String actionName, String data, byte[] binaryData) {
    PaintDispatcher paintDispatcher = Util.getWebToolkit().getPaintDispatcher();
    if (paintDispatcher != null) {
      paintDispatcher.notifyActionEvent(windowId, actionName, data, binaryData);
    }
  }

  @Override
  public HtmlPanel createHtmlPanel() {
    if (!isCompositingWindowManager()) {
      throw new IllegalArgumentException(
          "Not allowed to create HtmlPanel! Enable compositing window manager.");
    }
    HtmlPanel htmlPanel = new HtmlPanelImpl();
    htmlPanel.setFocusable(true);
    Util.getWebToolkit().getPaintDispatcher().registerHtmlPanel(htmlPanel);
    return htmlPanel;
  }

  @Override
  public HtmlPanel createHtmlPanelForWebContainerComponent(Container webContainer,
      JComponent componentParentOfHtmlPanel) {
    if (!isCompositingWindowManager()) {
      throw new IllegalArgumentException(
          "Not allowed to create HtmlPanel! Enable compositing window manager.");
    }
    HtmlPanel htmlPanel = new HtmlPanelImpl(webContainer, componentParentOfHtmlPanel);
    Util.getWebToolkit().getPaintDispatcher().registerHtmlPanel(htmlPanel);
    return htmlPanel;
  }

  @Override
  public void registerWebContainer(Container container) {
    if (!isCompositingWindowManager()) {
      throw new IllegalArgumentException(
          "Not allowed to create web container! Enable compositing window manager.");
    }
    Util.getWebToolkit().getPaintDispatcher().registerWebContainer(container);
  }

  @Override
  public boolean isCompositingWindowManager() {
    return Util.isCompositingWM();
  }

  @Override
  public boolean isDockingEnabled(Window window) {
    if (!isCompositingWindowManager()) {
      return false;
    }

    switch (Util.getDockMode()) {
      case "NONE":
        return false;
      case "ALL":
        return true;
      case "MARKED":
        return window instanceof Dockable;
      default:
        return false;
    }
  }

  @Override
  public void toggleWindowDock(Window window, boolean undock) {
    if (!isDockingEnabled(window)) {
      throw new IllegalArgumentException(
          "Not allowed to change dock state! Enable compositing window manager and docking mode in config.");
    }

    Util.toggleWindowDock(window, undock);
  }

  @Override
  public void toggleWindowDock(Window window) {
    if (!isDockingEnabled(window)) {
      throw new IllegalArgumentException(
          "Not allowed to change dock state! Enable compositing window manager and docking mode in config.");
    }

    Util.toggleWindowDock(window, !Util.isWindowUndocked(window));
  }

  @Override
  public boolean isUndocked(Window window) {
    if (!isCompositingWindowManager()) {
      throw new IllegalArgumentException(
          "Not allowed to check dock state of a window! Enable compositing window manager.");
    }

    return Util.isWindowUndocked(window);
  }

  @Override
  public boolean isTouchMode() {
    return Util.isTouchMode();
  }

  @Override
  public void registerCustomFileChooser(JFileChooser fileChooser, Window parent) {
    Util.getWebToolkit().getPaintDispatcher().registerFileChooserWindows(fileChooser, parent);
  }

  // ===========================================================================
  // Host properties
  // ===========================================================================

  /**
   * Explicit JVM system properties (the deployment's {@code jvmArgs}) win over runtime values, so
   * an existing installation keeps its configured behaviour when the application starts setting
   * properties itself.
   */
  @Override
  public String getProperty(String key) {
    if (key == null) {
      return null;
    }
    String sys = System.getProperty(key);
    return sys != null ? sys : propertyOverrides.get(key);
  }

  @Override
  public void setProperties(Map<String, String> properties) {
    if (properties == null || properties.isEmpty()) {
      return;
    }
    List<PropertyChangeEvent> events = new ArrayList<>(properties.size());
    // Serialise writers so old/new values of one batch are consistent; readers stay lock-free.
    synchronized (propertyOverrides) {
      for (Map.Entry<String, String> e : properties.entrySet()) {
        String key = e.getKey();
        if (key == null || key.isBlank()) {
          continue;
        }
        if (System.getProperty(key) != null) {
          AppLogger.info("Host property '" + key
              + "' is fixed by a system property (jvmArgs); the runtime value is stored but not effective.");
        }
        String oldValue = getProperty(key);
        if (e.getValue() == null) {
          propertyOverrides.remove(key);
        } else {
          propertyOverrides.put(key, e.getValue());
        }
        String newValue = getProperty(key);
        if (!Objects.equals(oldValue, newValue)) {
          events.add(new PropertyChangeEvent(this, key, oldValue, newValue));
        }
      }
    }
    for (PropertyChangeEvent ev : events) {
      boolean consumed = false;
      for (PrefixListener pl : propertyListeners) {
        if (ev.getPropertyName().startsWith(pl.prefix())) {
          consumed = true;
          try {
            pl.listener().propertyChange(ev);
          } catch (Exception ex) {
            AppLogger.error("Host property listener failed for " + ev.getPropertyName(), ex);
          }
        }
      }
      if (!consumed) {
        // consumers may subscribe lazily (the window decorator does so on its first paint and reads
        // the value then), so this is no error
        AppLogger.debug("Host property '" + ev.getPropertyName()
            + "' set at runtime has no live consumer yet; it applies where it is read later.");
      }
    }
  }

  @Override
  public void addPropertyChangeListener(String keyPrefix, PropertyChangeListener listener) {
    if (listener != null) {
      propertyListeners.add(new PrefixListener(keyPrefix == null ? "" : keyPrefix, listener));
    }
  }

  @Override
  public void removePropertyChangeListener(String keyPrefix, PropertyChangeListener listener) {
    if (listener != null) {
      propertyListeners.remove(new PrefixListener(keyPrefix == null ? "" : keyPrefix, listener));
    }
  }

  // ===========================================================================
  // Screenshots
  // ===========================================================================

  /** Reserved action name shared with the browser (suramadu-base.ts). */
  static final String SCREENSHOT_ACTION = "suramadu.screenshot";

  @Override
  public void copyScreenshot(Window window, boolean allWindows) {
    sendScreenshot(window, allWindows, false);
  }

  /**
   * Tells the browser which windows to capture: GUIDs and screen bounds, bottom of the stack first.
   * The browser composes the image from its own canvases, so it is exactly what the user sees. Runs
   * on the EDT, the only thread that may walk the window hierarchy safely.
   *
   * @param window window to capture, {@code null} for the active window
   * @param allWindows all showing application windows, with the target on top
   * @param requested true when answering the browser's hotkey request
   */
  private void sendScreenshot(Window window, boolean allWindows, boolean requested) {
    SwingUtilities.invokeLater(() -> {
      StringBuilder json =
          new StringBuilder("{\"requested\":").append(requested).append(",\"windows\":[");
      try {
        Window target = window;
        if (target == null) {
          Object active = Util.getWebToolkit().getWindowManager().getActiveWindow();
          target = active instanceof Window w ? w : null;
        }
        List<Window> windows = new ArrayList<>();
        if (allWindows) {
          // all showing application windows. Not via the owner chain: dialogs created without a
          // parent are owned by Swing's invisible shared owner frame, so the window behind them
          // is no owner at all. Bottom to top: every other window in creation order, then the
          // target with its own popups, so whatever the user was working in ends up on top.
          List<Window> front = new ArrayList<>();
          if (target != null) {
            collectShowing(target, front);
          }
          for (Window w : Window.getWindows()) {
            if (w.isShowing() && !front.contains(w)) {
              windows.add(w);
            }
          }
          windows.addAll(front);
        } else if (target != null) {
          collectShowing(target, windows); // the window and its popups, owner before owned
        }
        AppLogger.info("Screenshot: " + (allWindows ? "all windows" : "active window") + ", target="
            + (target != null ? target.getClass().getSimpleName() : "none") + ", windows="
            + windows.size());
        {
          boolean first = true;
          for (Window w : windows) {
            Object peer = WebToolkit.targetToPeer(w);
            if (!(peer instanceof WebWindowPeer webPeer) || webPeer.getGuid() == null) {
              continue;
            }
            java.awt.Rectangle b = w.getBounds();
            json.append(first ? "" : ",").append("{\"id\":\"")
                .append(webPeer.getGuid().replace("\\", "\\\\").replace("\"", "\\\""))
                .append("\",\"x\":").append(b.x).append(",\"y\":").append(b.y).append(",\"w\":")
                .append(b.width).append(",\"h\":").append(b.height).append('}');
            first = false;
          }
        }
      } catch (RuntimeException e) {
        AppLogger.error("Screenshot: could not determine the windows to capture", e);
      }
      json.append("]}");
      // an empty list makes the browser capture the whole desktop
      sendActionEvent((String) null, SCREENSHOT_ACTION, json.toString(), null);
    });
  }

  /** The window and its showing owned windows (popups, dialogs), owners before owned. */
  private static void collectShowing(Window w, List<Window> out) {
    if (!w.isShowing()) {
      return;
    }
    out.add(w);
    for (Window owned : w.getOwnedWindows()) {
      collectShowing(owned, out);
    }
  }

  // ===========================================================================
  // Web fonts
  // ===========================================================================

  /** DirectDraw's font registry, resolved by name: this module has no compile dependency on it. */
  private static final String WEB_FONT_REGISTRY = "org.webswing.directdraw.util.WebFontRegistry";
  private static volatile java.lang.reflect.Method webFontRegister;
  private static volatile boolean webFontRegistryMissing;

  /**
   * The toolkit lives on the boot class path; DirectDraw and the app services live in the
   * launcher's shared class loader (WEB-INF/lib), so Class.forName(name) from here cannot see it.
   * The connection service implementation comes from the app services, so its class loader is
   * exactly the one DirectDraw was loaded by, and the registry instance is the one DirectDraw
   * reads.
   */
  private static java.lang.reflect.Method resolveWebFontRegister() {
    java.lang.reflect.Method m = webFontRegister;
    if (m != null || webFontRegistryMissing) {
      return m;
    }
    ClassLoader servicesLoader = null;
    try {
      Object connection = Services.getConnectionService();
      servicesLoader = connection != null ? connection.getClass().getClassLoader() : null;
    } catch (RuntimeException | LinkageError e) {
      // services not initialised: fall back to the generic loaders below
    }
    ClassLoader[] loaders = {servicesLoader, Thread.currentThread().getContextClassLoader(),
        ClassLoader.getSystemClassLoader(), WebswingApiImpl.class.getClassLoader()};
    for (ClassLoader loader : loaders) {
      try {
        m = Class.forName(WEB_FONT_REGISTRY, true, loader).getMethod("register",
            byte[].class, byte[].class);
        webFontRegister = m;
        AppLogger.info("Web font registry resolved in " + m.getDeclaringClass().getClassLoader());
        return m;
      } catch (ClassNotFoundException | NoSuchMethodException | LinkageError e) {
        // try the next loader
      }
    }
    webFontRegistryMissing = true;
    AppLogger.warn("Web font registration unavailable: " + WEB_FONT_REGISTRY + " not found; tried "
        + java.util.Arrays.toString(loaders));
    return null;
  }

  @Override
  public String registerWebFont(byte[] ttf) {
    return registerWebFont(ttf, null);
  }

  @Override
  public String registerWebFont(byte[] ttf, byte[] woff2) {
    java.lang.reflect.Method m = resolveWebFontRegister();
    if (m == null) {
      return null;
    }
    try {
      return (String) m.invoke(null, ttf, woff2);
    } catch (java.lang.reflect.InvocationTargetException e) {
      AppLogger.error("Web font registration failed.", e.getCause());
    } catch (IllegalAccessException e) {
      AppLogger.error("Web font registration not accessible.", e);
    }
    return null;
  }

  public class WebswingUrlStateChangeEventImpl implements WebswingUrlStateChangeEvent {

    private String url;
    private WebswingUrlState state;
    private WebswingUrlState oldState;

    WebswingUrlStateChangeEventImpl(String url, WebswingUrlState state, WebswingUrlState oldState) {
      this.url = url;
      this.state = state;
      this.oldState = oldState;
    }

    @Override
    public String getFullUrl() {
      return url;
    }

    @Override
    public WebswingUrlState getState() {
      return state;
    }

    @Override
    public WebswingUrlState getOldState() {
      return oldState;
    }
  }

  public class WebswingUserInfo implements WebswingUser {
    private String userId;
    private Map<String, Serializable> userAttributes = Collections.emptyMap();

    WebswingUserInfo(String userId, byte[] attribs) {
      super();
      this.userId = userId;
      if (attribs != null) {
        try {
          this.userAttributes = Services.getConnectionService().deserializeUserAttributes(attribs);
        } catch (IOException e) {
          AppLogger.error("Could not deserialize user attributes!", e);
        }
      }
    }

    @Override
    public String getUserId() {
      return userId;
    }

    @Override
    public Map<String, Serializable> getUserAttributes() {
      return userAttributes;
    }

    @Override
    public String toString() {
      return getUserId();
    }
  }
}
