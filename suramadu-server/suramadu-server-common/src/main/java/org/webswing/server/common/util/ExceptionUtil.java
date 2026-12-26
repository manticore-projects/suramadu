package org.webswing.server.common.util;

import java.io.PrintWriter;
import java.io.StringWriter;

public final class ExceptionUtil {

  private ExceptionUtil() {}

  public static String getStackTrace(Throwable throwable) {
    if (throwable == null) {
      return "";
    }
    StringWriter result = new StringWriter();
    throwable.printStackTrace(new PrintWriter(result, true));
    return result.toString();
  }

  /** Returns the class name without package and the message, {@code "IOException: disk full"}. */
  public static String getMessage(Throwable throwable) {
    if (throwable == null) {
      return "";
    }
    String type = throwable.getClass().getName();
    String message = throwable.getMessage();
    return type.substring(type.lastIndexOf('.') + 1).replace('$', '.') + ": "
        + (message == null ? "" : message);
  }
}
