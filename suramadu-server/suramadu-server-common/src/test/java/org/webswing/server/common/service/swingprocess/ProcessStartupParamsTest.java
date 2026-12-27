package org.webswing.server.common.service.swingprocess;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcessStartupParamsTest {

  @Test
  void onlyHashesReachTheCommandLine() {
    String hash = "0123456789abcdef".repeat(4);
    ProcessStartupParams params = new ProcessStartupParams();
    params.setCachedFonts(List.of(hash, "x -javaagent:/tmp/a.jar", hash + " ", "", hash + "\n"));
    assertEquals(hash, params.getCachedFonts());
    params.setCachedFonts(Collections.nCopies(500, hash));
    assertEquals(50, params.getCachedFonts().split(",").length);
    params.setCachedFonts(null);
    assertEquals("", params.getCachedFonts());
  }
}
