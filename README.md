<div align="center">

# Suramadu 27.5

### Swing in the Browser

[![Build](https://img.shields.io/github/actions/workflow/status/manticore-projects/suramadu/Gradle.yml?branch=master&style=for-the-badge&logo=githubactions&logoColor=white&label=Build)](https://github.com/manticore-projects/suramadu/actions/workflows/Gradle.yml)
[![CodeQL Findings](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fmanticore-projects%2Fsuramadu%2Fbadges%2Fcodeql.json&style=for-the-badge&logo=github&logoColor=white)](https://github.com/manticore-projects/suramadu/actions/workflows/codeql.yml)
[![Known CVEs](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fmanticore-projects%2Fsuramadu%2Fbadges%2Fcve.json&style=for-the-badge&logo=owasp&logoColor=white)](https://github.com/manticore-projects/suramadu/actions/workflows/dependency-check.yml)
[![Version](https://img.shields.io/badge/Version-27.5-orange?style=for-the-badge)](https://github.com/manticore-projects/suramadu/releases)
[![JDK 17+](https://img.shields.io/badge/JDK-17%2B%20%7C%2021%20%7C%2025%20%7C%2027-blue?style=for-the-badge&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Node.js 24](https://img.shields.io/badge/Node.js-24%20LTS-339933?style=for-the-badge&logo=nodedotjs&logoColor=white)](https://nodejs.org/)
[![License: AGPL v3](https://img.shields.io/badge/License-AGPL%20v3-red?style=for-the-badge)](https://www.gnu.org/licenses/agpl-3.0)
[![Build](https://img.shields.io/badge/Build-Gradle%20%7C%20Maven-02303A?style=for-the-badge&logo=gradle&logoColor=white)](https://gradle.org/)
[![GitHub](https://img.shields.io/github/stars/manticore-projects/suramadu?style=for-the-badge&logo=github)](https://github.com/manticore-projects/suramadu)

<br/>

*Run any Java Swing application inside a modern web browser — pure HTML5, zero plugins, zero client-side installation.*

<br/>

[Getting Started](#getting-started) · [Build](#build-instructions) · [Browser Tips](#browser-configuration-tips) · [Upgrading](#upgrading-from-the-webswing-named-releases) · [What's New](#whats-new) · [Architecture](#architecture)

---

</div>

## Overview

**Suramadu** renders Java Swing applications into an HTML5 Canvas and delivers them to any browser over a WebSocket. Your application runs unchanged on the server; the browser only draws the window.

The project is a fork of **WebSwing v20.2.5**, the last release published under the GNU AGPL v3. It is maintained by [Manticore Projects](https://manticore-projects.com) to keep that codebase running on current JDKs, with a focus on modern JDK compatibility, security hardening and build toolchain modernization.

> **Suramadu is not affiliated with, endorsed by, or supported by Webswing Limited or Webswing s.r.o.**

### About the name

The [Suramadu](https://en.wikipedia.org/wiki/Suramadu_Bridge) is the bridge that crosses from Java to the island of Madura — 5.4 km of cable-stayed span across the Madura Strait, first proposed in the 1960s and finally opened in 2009. It seemed a fitting name for software whose whole job is carrying Java across to somewhere else.

### Source availability

Suramadu is licensed under the GNU AGPL v3. If you interact with a running instance over a network, you are entitled to the complete corresponding source of that instance under section 13 of the licence.

The complete corresponding source for every released version is in this repository. Releases are tagged; deployed instances link back here.

---

## What's New

### Preview 27.6: A Quarter of the Traffic, Twice the Frames (coming in January 2027)

**Swing over a distant line now feels like Swing.** Suramadu speaks its own language to the browser,
built for one job: drawing Swing applications. And it no longer waits for each picture to arrive
before it sends the next.

<p align="center">
  <img src="wire-benchmark.svg" alt="Thailand to Germany: 176 KB before, 53 KB now; 185 frames before, 429 now" width="840"/>
</p>

Measured on a real line, not in a laboratory: a server in Germany, a user in Thailand, some 9,000 km
and 200 ms apart. **70% less traffic and 2.3 times the frames, each one arriving as fast as before.**
You change nothing for it: no application code, no configuration, no plugin.

**How we got there, in three steps**

| | 1. Google Protobuf | 2. Our own Protobuf | 3. Wire |
|---|---|---|---|
| What it is | generated code and Google's library | the same bytes, our own small reader and writer | our own format, predicts instead of repeating |
| Sent to the browser ¹ | 240 KB | 240 KB | **63 KB** |
| Received from it ¹ | 17.5 KB | 17.5 KB | **0.6 KB** |
| Generated Java code | 163,000 lines | **none** | **none** |
| Writing a frame of 4 KB ² | 0.28 ms | **0.17 ms** | |
| Reading an input event ² | 0.025 ms | **0.005 ms** | |
| First messages after a start ² | 266 ms | **75 ms** | |

<sub>¹ The same 48 seconds of work in Firefox, compressed size, fonts cached. ² Computing time in Java for the message format alone, on a small 2.1 GHz server. Steps 1 and 2 produce identical bytes.</sub>

**Smaller attack surface**

- **Google's Protobuf library is gone from the server**, and with it 163,000 lines of generated code
  and every use of `sun.misc.Unsafe` it brought along. One library less to watch, patch and explain
  to an auditor.
- **What replaces it is small enough to read.** It was compared with the original on 32,000 random
  messages and 184,000 decoding attempts, damaged data included: the same result every time.
- **Built for hostile input:** every message is limited in size and depth. Wire messages also carry a
  checksum, and one that doesn't fit ends the connection instead of being guessed at.
- **In the browser**, the calculations run in WebAssembly, which has no access to the page, the
  network or the disk.

**Lighter on the network**

- **A quarter of the bytes** for the drawing, 3% for keyboard and mouse. That counts on mobile
  networks, VPNs and lines that a whole branch has to share.
- **Fonts travel once.** The browser keeps them, so a returning user doesn't load them again.
- **An idle session is nearly silent**: about 100 bytes in 22 seconds instead of 11 KB.

**More frames where the line is long**

- **Before:** one frame per round trip. At 200 ms that's five per second at best, however fast the
  line is.
- **Now:** as many frames are on their way as fit into the round trip, which leaves room for about 25
  per second at that distance. Scrolling and dragging run smoothly.
- **It adapts by itself.** In a local network nothing changes. When a line gets slow, Suramadu holds
  back instead of showing the user the past.

Details, limits and the off switch: [Wire Format](#wire-format) and
[Distant Lines](#distant-lines). Try it on your own line with the
[built-in benchmark](suramadu-benchmark/src/main/resources/org/webswing/benchmark/README.md).

### File Dialogs, Downloads & a Slimmer Server (27.5)

- **`webswing.isolatedFs` is enforced again.** File dialogs, downloads and deletions stay inside the
  transfer folder, symbolic links included.
- **Sandbox directory per dialog.** A dialog can be limited to one server directory: users can go
  down, but never up.
- **Normal browser downloads by default.** Files appear in the browser's download list again and
  open from there. The Save As dialog is opt-in, and now confirms what it saved.
- **The WAR shrinks from 32 MB to 20 MB.** 38 of 91 third-party jars are gone, among them Guice,
  Guava, BCEL, Commons Lang, IO, Codec, Collections and CLI, Mustache, JSVG, LZ4, Tyrus, Conscrypt
  and ASM. The JDK or a few lines of our own code do their work. This leaves fewer libraries to patch, and a faster server start.
- **Application classes stay as compiled.** The class loader redirects calls by changing only the
  call itself, no longer rewriting the class. It is about 20 times faster, and stack traces keep
  their line numbers.
- **The connection from the application to the server** uses the JDK's own WebSocket client. All
  settings (truststore, host name check, proxy, timeouts) work as before.
- **The SBOM lists what is shipped**, without compile, test and analysis tools.
- **Headless Java runtimes and slim containers work.** Applications died at startup with an
  `UnsatisfiedLinkError` if the runtime had no `libawt_xawt.so` (`*-jre-headless` packages) or the
  host had no X11 client libraries. Suramadu detects both and uses the JDK's headless AWT library
  instead, with nothing to configure. Everywhere else the runtime is used as before.
- **HTTPS only without `org.webswing.server.http.port`** no longer stops the server at startup.

**Check when upgrading:** with `webswing.isolatedFs` on, dialogs could previously leave the transfer
folder. An application that relied on this needs `webswingFileDialogSandbox` for the directory, or
`isolatedFs` off. A custom security module which used one of the removed libraries from the server
must bring its own copy (`classPath` of the module).

See [File Dialogs and Downloads](#file-dialogs-and-downloads) and
[Browser Configuration Tips](#browser-configuration-tips).

### Screenshots, Runtime Theming, Web Fonts & Host Properties (27.4)

Users can put a screenshot of any window on the clipboard with one key press, and the
application can now configure Suramadu from its own code at runtime, no `jvmArgs` or
`fontConfig` needed.

- **Screenshot to the clipboard.** `Ctrl+Alt+S` copies the active window, title bar included, as
  a PNG at the display's full resolution: ready to paste into an e-mail or a ticket.
  `Ctrl+Alt+Shift+S` captures all open windows of the application with the active one on top,
  e.g. an error dialog together with the window behind it. The image is composed in the browser from what the user actually
  sees; AltGr combinations are not affected. Applications can offer the same as a button
  (e.g. in an error dialog) via `copyScreenshot(window, allWindows)`. Where the browser does not
  permit a direct clipboard write, or on plain HTTP, the image is shown in the copy bar with a
  download link instead. Off switch: `screenshot: false`.
- **Web fonts from the application.** `registerWebFont(byte[] ttf)` hands a TrueType font to
  DirectDraw, which then renders its text natively in the browser instead of as glyph images.
  Fonts are identified by content hash and by the face name parsed from the same bytes the
  application renders with, so configured and actual font names can no longer disagree. Fonts
  neither registered nor configured are logged once, with the list of registered faces.
- **Fonts shipped by the application.** An application can include
  `META-INF/webfonts.properties` mapping Java's logical fonts (and further faces) to TTFs inside
  its own jar. When the deployment has no `fontConfig`, Suramadu reads this file at JVM start and
  builds the font configuration from it, so neither font files nor font settings are needed on the
  host. Any `fontConfig` the deployment does define takes precedence.

  ```properties
  dialog      = com/example/fonts/Roboto-Regular.ttf
  dialog.bold = com/example/fonts/Roboto-Bold.ttf
  monospaced  = com/example/fonts/RobotoMono-Regular.ttf
  font.medium = com/example/fonts/Roboto-Medium.ttf
  ```
- **Reliable font loading in the browser.** Font faces load through the FontFace API and a frame
  is drawn only once its fonts have loaded (5 s safety limit). Previously a 100 ms poll let early
  frames render in a fallback font.
- **Window theme.** `setWindowTheme(primary, secondary, accent, contentBg, titleFont)` themes the
  window decorations in one call. Open windows repaint at once, and `null` resets a value.
- **Generic host properties.** `getProperty`, `setProperties(Map)` and
  `addPropertyChangeListener(prefix, …)` give access to any host property. Runtime values sit on
  top of the system properties; keys no listener covers are logged.
- **Theme-driven.** Decoration colours and the title font also follow the look-and-feel: put the
  same keys into a FlatLaf theme `.properties` and dark-mode switches restyle the title bars.
- Lookup order: `-D` system property → `UIManager` → runtime value → built-in default.
  `titleHeight` and `borderWidth` are read once at startup.
- **Fully backward compatible.** Existing `jvmArgs` and `fontConfig` keep working and keep
  precedence, so installations look and behave as before until their configuration is removed.
  Applications written for WebSwing 20.2.5 need no change; the new API methods are default methods.

```java
WebswingApi api = WebswingUtil.getWebswingApi();   // null outside Suramadu
if (api != null) {
        api.setWindowTheme(navy, gray, orange, panelBg, titleFont);
    api.setProperty(WebswingApi.WINDOW_THEME_TITLE_HEIGHT, "24");  // before the first window
    api.registerWebFont(ttfBytes);                                  // before first paint
    api.copyScreenshot(errorDialog, true);                          // e.g. from a button
}
```

All signatures use JDK types only, so applications without a compile-time dependency can call
them reflectively on the object returned by the toolkit's `getApi()`.

### Leaner Client & Supply Chain (27.3)

A dependency-hygiene release: the client sheds its legacy JavaScript libraries in favour of
native browser APIs, and the whole build — Java modules and npm lockfiles alike — is now
continuously scanned with OWASP Dependency-Check. The WAR shrinks by roughly 6 MB.

- **Native print preview.** Print jobs open the PDF directly and the browser's built-in viewer
  renders it (zoom, print, download included). The bundled pdf.js viewer — a 2020-vintage
  `pdfjs-dist-viewer-min` 2.4 carrying CVE-2024-4367 and an unpatched tail behind it — is gone.
- **Native file upload.** `blueimp-file-upload` (and with it `jquery.iframe-transport` and its
  vendored `jquery.ui.widget` copy) is replaced by a plain `XMLHttpRequest` upload core: same
  server protocol, same drag & drop and combined progress, fewer moving parts. Upload error
  responses are now rendered strictly as text, never as HTML.
- **Dead dependencies removed.** `bootstrap-sass` (Bootstrap 3, EOL since 2019) and `jquery-ui`
  were declared but never imported; both are dropped from the dependency tree.
- **OWASP Dependency-Check in the build.** `gradle dependencyCheckAggregate` scans every module
  against the NVD, including the npm lockfiles of the frontend and DirectDraw JavaScript —
  see the [Security](#security) section.

### Client Experience (27.2)

The clipboard and file-transfer round trips were reworked around modern browser APIs, so the
common actions — copy, paste, open a file, save a file — take one step instead of several.
Everything here degrades gracefully: on plain-HTTP origins and older browsers the previous flows
are kept as fallbacks, and the Java `JFileChooser` / `Clipboard` APIs are unchanged.

- **Direct clipboard copy & paste.** Copying inside the Swing application places the content on the
  system clipboard in a single `Ctrl+C` — no intermediate dialog, no second keystroke. The
  browser's asynchronous Clipboard API is armed within the copy gesture and resolved when the
  server's clipboard content arrives; in-app *Copy* buttons and multi-step copies write silently
  too. Pasting reads the local clipboard directly, with the permission prompt moved to session
  start instead of interrupting the first paste. On plain-HTTP origins the previous copy-bar /
  paste-dialog flow is used instead. Off switch: `directClipboard: false`.
- **One-step file open.** When an application requests a local file, the browser's native file
  picker opens immediately; the chosen file uploads and the `JFileChooser` confirms itself, so the
  user no longer steps through pick → upload → select → *Open*. Files can also be dropped anywhere
  in the window while a dialog is open. A completed upload now auto-approves a visible
  (server-browsing) chooser as well (`webswing.uploadAutoApprove`, default on).
- **Per-dialog local / server choice.** An application can decide, per dialog, whether a chooser
  browses the client or the server — no global switch required. See
  [File Dialogs and Downloads](#file-dialogs-and-downloads).
- **Native Save As.** On Chromium, downloads can stream to a user-chosen location through the
  browser's save dialog (`directSave: true`; off by default since 27.5).
- **Installable app window (PWA).** A web manifest lets the application install as a standalone
  window — no tab strip or address bar, a taskbar icon per deployment. In fullscreen on Chromium,
  system shortcuts (`Ctrl+W`, `Ctrl+T`) reach the Swing application instead of the browser via the
  Keyboard Lock API.
- **Accidental-close protection.** Closing the browser tab or window during a live session asks for
  confirmation; navigations the application itself triggers (shutdown, logout, redirects) never
  prompt. Off switch: `warnOnClose: false`.

### Rendering Reliability (27.1)

- **No more UI corruption on slow connections.** On a slow or congested link, the browser could
  draw parts of the UI with the wrong colours, shapes or text. Cause: the server's DirectDraw
  constant cache recycled ids *within* a single large frame, while the browser applies a frame's
  constants in a different order than the server allocated them. The cache now never evicts an
  entry used in the current frame and grows instead (`LRUDrawConstantPoolCache`).
- **Slow sessions no longer collapse.** After 5 s without a paint acknowledgement the server used
  to reset its cache and re-send everything, fonts included, to exactly the client that was
  already too slow: a feedback loop down to under 1 frame per second. The timeout now resumes
  sending without a reset.
- **Cache reset race fixed.** A browser resize, reconnect or recording start could reset the
  cache while a frame was being encoded. Resets now happen only between frames.

### JDK Compatibility

Recommended standard OpenJDK distributions: [Eclipse Temurin](https://adoptium.net/), [BellSoft Liberica](https://bell-sw.com/pages/downloads/), or [Amazon Corretto](https://aws.amazon.com/corretto/).

| JDK |    Status    | Temurin Support | Notes                                                     |
|:---:|:------------:|:---------------:|:----------------------------------------------------------|
| 17 (LTS) | 🔶 Supported | Oct 2027 | Toolchain of the build                                    |
| 21 (LTS) | ✅ Supported  | Dec 2029 |                                       |
| 23 | ✅ Supported  | ⛔ EOL (Mar 2025) | Non-LTS, 6-month lifecycle                                |
| 25 (LTS) | ✅ Supported  | Sep 2031 | Current LTS                                               |
| 26 | ✅ Supported  | ⛔ EOL (Sep 2026) | Non-LTS; requires `--sun-misc-unsafe-memory-access=allow` |
| **27** | ✅ **Supported** | Mar 2027 | Non-LTS; dedicated `*27` toolkit variant, selected automatically |

All internal APIs adapted for the post-JDK-11 module system — no `--illegal-access=permit`, no `-noverify` required.

JavaFX applications require JDK ≤ 26 — there is no JavaFX toolkit variant for JDK 27 yet; the launcher refuses the combination explicitly.

### JDK 27 Support

Suramadu 27.0 adds a dedicated toolkit variant (`suramadu-app-toolkit-java27`) for JDK 27,
where the applet-era `sun.awt.AppContext` was removed from the JDK: `SunToolkit.postEvent()`
lost its `AppContext` parameter, `SunToolkit.getDataTransferer()` moved to
`sun.awt.ComponentFactory`, the `jdk.jsobject` module is gone, and
`java.awt.peer.WindowPeer` gained `getAppropriateGraphicsConfiguration()`.

Nothing to configure: the right variant is chosen per application JVM — the launcher puts
exactly one of `suramadu-app-toolkit-java11` / `suramadu-app-toolkit-java27` on the boot
classpath, and the patched `sun.awt.PlatformGraphicsInfo` selects by `Runtime.version()`.
A JDK 27 session announces itself in the application log:

```
Loaded Webtoolkit org.webswing.toolkit.WebToolkit27
Toolkit.toolkit field has been set to: org.webswing.toolkit.WebToolkit27@5a8e6209
GraphicsEnvironment is org.webswing.toolkit.ge.WebGraphicsEnvironment27 (headless, JDK patch active)
```

On JDK 27 the launcher additionally passes `--enable-final-field-mutation=ALL-UNNAMED`
([JEP 500](https://openjdk.org/jeps/500)) and serves `netscape.javascript.JSObject` from
the boot classpath instead of patching the removed `jdk.jsobject` module. Server and
application JVMs are independent — the Jetty server itself also runs on JDK 17–27.

### Post-Quantum Hybrid TLS (JDK 27)

Because Suramadu already runs on JDK 27, its HTTPS sessions can be protected against
*harvest now, decrypt later* attacks today. JDK 27's TLS 1.3 stack ([JEP 527](https://openjdk.org/jeps/527))
negotiates the hybrid key exchange **X25519MLKEM768** (ECDHE + ML-KEM, FIPS 203) by default and
falls back to classical groups for clients that don't offer it.

To use it:

1. Run the **server JVM** on JDK 27 or later (`JAVA_HOME` or `/etc/default/suramadu`).
2. Let **Suramadu terminate TLS itself** (Jetty HTTPS in `jetty.properties`, served by the JDK's
   own TLS provider). Behind a reverse proxy (nginx, Apache, a load balancer) the proxy's TLS
   library decides instead: OpenSSL 3.5+ supports the same group.
3. Use a current browser: Chrome / Edge 131+, Firefox 132+.

No configuration is needed. Check it:

```bash
openssl s_client -connect suramadu.example.com:8443 -groups X25519MLKEM768 -brief </dev/null
#   Negotiated TLS1.3 group: X25519MLKEM768          (needs OpenSSL 3.5+ on the client)
```

or in Chrome DevTools → *Security* → *Connection*: `X25519MLKEM768`.

Only the key exchange becomes post-quantum; the server certificate stays classical (RSA / ECDSA).
That is what protects recorded traffic. JDK 27 is not an LTS release: if you prefer to stay on
JDK 25 LTS, you get the same automatically with the next LTS. The Docker image (Temurin JRE 21)
does not include it.

**Beware:** JetBrains Runtime modifies AWT's internal keyboard focus dispatch, which breaks when the toolkit is replaced. Mouse events are unaffected because they bypass the patched focus path.

### Demo

Try the [Online JSQLFormatter running on Suramadu](http://jsqlformatter.manticore-projects.com/jsqlformatter/demo.html?args=-c%20OoSQKgEgBApgHlAggZSgCgFBWz7yCiAMvgMJhQBUWuOAYgEoDyAslAMYBmMAdAE4wAHAPrwoASmrYANFA5xeSVJho4CxMtgCWAEyFsArr34A7NgE8hHXgHsAtpJWOZc3gEMALjAe4GLdndtrY24XDxghAAsAZ3dvHGAIfHp8dCgdPUMTc0sbWxl0gyMYUwtNY3drGQA3VwAbfXDtMPEoEAA5VLwiUnI03UKsiys7OMcx8YnJqencfP7M4uyyitGZtfWNyZlmVzg0WXluGvrG5rEoY4ahJs9VzfuHx19WNgCgkPkwyJiD3jvHgGA1ptNpJKAAKUY7XYXD4ghECHg-yBKMejA6LiOdSuNxgUAAPABeWBwLEna5hZGo6ljADiTAAqgAFKAAIQAmrgCgsSjkRjSBdS5hkirzltZxFTEG0ACJ9EWDITiqDEgBcrMYjAA0kISAz6Mk2iR2asGW0QOikIRCKs1D1sOrNTq9Qb8EaTesZABGVbPKDafR1SWzfy1WpCdxmAQwKKKdC27oaAD0FAA1FAZfQQAA1dq0oTIcD4NCIc4UJNUqhjP2vWyBYKvMNhNzhyPRqCuKntUH0CFQjr7VSJ8g7Pbyxu1Zt1CNR8L8DgtArWJueFsz6NCedU9Y1t4N5eT1fTtteGkJJIpdIxDz6WPQ-YAchID5kD4gD+D1PpjGZbM5S5XGA1xPT9NgZQs2lpVIAMPIDj1nTcYAXc4JDtDRQ1qbgl30cogIEVxeEjVYZDYARuFeHDV3wwiLG0GM2GIjCsP6A8p1qRiJ2YvRWKPVtZygAAfASoA-NAIBIVURME4SwGsXUIgI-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-57mNee-iL14DdmKsrqc+uwP2BJucj1+8+NBuoCWjjzo9gby2KJ9wK8sHtc0-m7gJbkXQItdsbvfrL06feKZ-uH5CvOfrdR+flAarugHf1aSllFKE8A9R7F-bzvJVHerMb-LFuGc25u-j1dYfI+rn9wr3x09aSF9q++57v5rgV9vQG7eezIkRtrrmy1mzW-Q-SfD6NyPUeY+4Gn5Xjy1eEeb4VWcf0ifLTaHv3rVX2nAMCk0Z-vXu7NwPnoXoqoKAAR9gPl9sPHXFAVFIPmvusBvlxGfsNqumNufFlNklrlvECMbHDBjIMIfIcCTtUqfGettnomrlbENFZjgGdswnVLOETnPuCqviBJ8mKl-vBMGgANxAA$$) <img width="33%" alt="JSQLFormatter Screenshot" align="right" src="https://github.com/user-attachments/assets/93786995-983b-4b94-93a5-a3499f084e70" />


### Features

- **Truly headless operation on Linux** — no X server, no Xvfb, no virtual framebuffer. AWT initialises against an `--patch-module`–injected `GraphicsEnvironment` + `FontManagerFactory` that never open an X11 display. A `*-jre-headless` JDK package is sufficient; container images shrink accordingly.
- **Shiro Security Plugin** with hot configuration reloading provides authorization via AD/LDAP/Database/Text Files with or without 2FA (Second Factor authorization)
- **SVG Application Icons**
- better server start scripts supporting SSL certificate registration and WAR version numbers
- Deduplication of the java libraries in the WAR file, reducing the size drastically
- **Network resilience** for flaky corporate VPNs (Netskope, Zscaler) — HTTP/2 via ALPN on the JDK's own TLS stack (no native TLS library), per-socket TCP keepalive, 5-minute idle timeouts, TLS session resumption, tuned thread pool with `LowResourceMonitor`

### Build & Runtime Modernization

- **Node.js 24 LTS** — migrated from Node 10; Webpack 5, TypeScript 5, Dart Sass
- **Gradle build system** — fast, incremental builds
- **All dependencies updated** — Jetty 12, Jackson 3, Log4j2, SLF4J 2.0, Apache Shiro, and more

### Performance

- **Own wire format** *(27.6)* — a quarter of the traffic of compressed Protobuf, see [Wire Format](#wire-format)
- **Several frames in flight** *(27.6)* — more than twice the frames on distant lines, see [Distant Lines](#distant-lines)
- **SSE/AVX-optimized PNG encoding** via [zpng-java](https://manticore-projects.com/FPNG-Java/index.html) — hardware-accelerated image compression in the DirectDraw rendering pipeline
- **Browser-side font rendering** — text is rendered as font names + coordinates instead of server-side glyph bitmaps, reducing WebSocket bandwidth by up to 80%
- **GZIP/Brotli pre-compression** for all static assets (reducing the JS size from 5 MB to less than 1 MB), GZIP compression for all content (JSON)
- **Faster text drawing** *(27.1)* — runs of characters are drawn with one `fillText` call instead of one per character, with cached text measurements; per-character fallback only where browser and server metrics disagree. Text-heavy redraws render about twice as fast (benchmark: 17 → 9 ms median, 95th percentile 30 → 13 ms)
- **Faster image decoding** *(27.1)* — images are decoded with `createImageBitmap` straight from the binary data, off the main thread, instead of building base64 data URLs
- **Less work on the Swing event thread** *(27.1)* — PNG encoding of images happens lazily on the sender thread instead of while painting; image identity is hashed directly from the raster; fewer allocations per encoded frame
- **Built-in DirectDraw benchmark** *(27.1)* — a self-driving Swing application (`/benchmark`: table scrolling, icons, vector graphics, image flood), per-frame server and client timings written to CSV (`-Dwebswing.benchmarkStatsFile`), an analyzer and a reproducible browser launcher. See [the benchmark README](suramadu-benchmark/src/main/resources/org/webswing/benchmark/README.md)
- **Experimental Web Worker rendering** *(27.1, off by default)* — see [the dedicated section](#experimental-directdraw-rendering-in-a-web-worker-off-by-default) for measurements and why it stays disabled

### Security

The fork is hardened for the deployments it was built for.

[![Known Vulnerabilities](https://snyk.io/test/github/manticore-projects/suramadu/badge.svg?style=flat-square)](https://snyk.io/test/github/manticore-projects/suramadu)
[![Semgrep](https://github.com/manticore-projects/suramadu/actions/workflows/semgrep.yml/badge.svg)](https://github.com/manticore-projects/suramadu/actions/workflows/semgrep.yml)
[![Semgrep](https://img.shields.io/badge/semgrep-scanning-green?style=flat-square&logo=semgrep)](https://semgrep.dev)

**Continuous monitoring** via OWASP Dependency-Check (dependency CVEs, Java and npm), Snyk, Semgrep (SAST/OWASP Top 10), SpotBugs (bytecode analysis), and Codacy (code quality). CycloneDX SBOM generated with every release.

**Dependency scanning** *(27.3)* — OWASP Dependency-Check runs as a single Gradle aggregate over
all modules: Java runtime classpaths plus the npm lockfiles of the frontend and DirectDraw
JavaScript, matched against the NVD with the Node-Package and RetireJS analyzers. Findings are
triaged, not silenced: vulnerable or dead dependencies are removed or replaced first
(pdf.js viewer, blueimp-file-upload, bootstrap-sass in this release), and the few remaining
suppressions carry a written justification, reviewer and date in
`config/dependency-check/suppressions.xml`. As of 27.3 the scan reports **zero findings**.

**Proactive hardening** against entire vulnerability classes — not just known CVEs: deserialization allowlists (CWE-502), SSRF scheme validation (CWE-918), XSS content-type enforcement (CWE-79), Zip Slip / path traversal protection (CWE-22), log injection sanitisation (CWE-117), AES-CBC→AES-GCM migration, and HMAC-signed file identifiers.

**Crypto policy** — `run.sh`, the systemd unit and the OpenRC script enforce strong keys by default
(`CRYPTO_POLICY=strict`): at every start `suramadu-crypto.sh` derives a `java.security` override
from the installed JDK's own defaults and tightens them to RSA / DSA / DH ≥ 2048 bit, EC ≥ 256 bit,
TLS ≥ 1.2, no static-RSA key exchange and no MD5 / SHA-1 certificates. The override reaches the
server JVM **and every application JVM it launches** through `JDK_JAVA_OPTIONS` (children inherit
it; their log shows `NOTE: Picked up JDK_JAVA_OPTIONS`). This covers LDAPS to Active Directory,
JDBC over TLS and outgoing HTTPS. Certificates in `SSL_CERTS` that fall below the policy are not
imported, and a weak key in the server keystore stops the start before a running instance is
touched.

| Setting | Default | Meaning |
|---|---|---|
| `CRYPTO_POLICY` | `strict` | `jdk` = JDK defaults only, nothing enforced |
| `MIN_RSA_BITS` | `2048` | RSA / DSA / DH minimum (BSI TR-02102-1 asks ≥ 3000 for new keys) |
| `MIN_EC_BITS` | `256` | EC minimum |
| `CRYPTO_EXTRA` | — | file with further `java.security` lines, appended verbatim |
| `LDAP_VERIFY_HOSTNAME` | `false` | `true` turns LDAPS host-name verification on (recommended once the AD certificate matches the configured host name) |

Set them in `run.sh`, as environment variables, or in `/etc/default/suramadu` /
`/etc/conf.d/suramadu`. If a backend (AD, database) still presents a 1024-bit or SHA-1 chain,
the connection now fails with `Certificates do not conform to algorithm constraints`. Renew that
certificate, or as a stop-gap set `CRYPTO_POLICY=jdk` and plan the renewal.

**Runtime** — non-root Docker container on Eclipse Temurin JRE 21 (Ubuntu Noble), multi-stage build excluding source and build tools from the image.

**Supply chain** — CycloneDX SBOM output supports transparency requirements under NIST SP 800-218 and the EU Cyber Resilience Act.

---

## Getting Started

### Prerequisites

| Component | Version |
|-----------|---------|
| JDK | 17 or later, up to and including **JDK 27** (21+ recommended; [Eclipse Temurin](https://adoptium.net/)). A **headless** JDK distribution is sufficient on Linux servers — see below. |

**No X server, no Xvfb, no virtual framebuffer required.** Suramadu runs truly headless on Linux via `--patch-module java.desktop` replacements for `GraphicsEnvironment`, `PlatformGraphicsInfo`, and `FontManagerFactory`. The standard `*-jre-headless` package from your distribution (or any JRE/JDK without the GUI dependencies) is enough. `DISPLAY` is explicitly unset by the startup script; nothing in the child Swing JVM attempts a display connection.

The X11 client libraries (`libX11`, `libXext`, `libXi`, `libXrender`, `libXtst`) are not needed either: if `libawt_xawt.so` is missing or cannot be loaded, applications use the JDK's `libawt_headless.so`. The server log shows which runtime this applies to. `-Dwebswing.awt.useHeadlessLibrary=true` or `false` on the server overrides the detection.

### Quick Start

```bash
# Download the latest release
curl -LO https://github.com/manticore-projects/suramadu/releases/latest/download/suramadu-27.5.0.zip
unzip suramadu-27.5.0.zip
cd suramadu-27.5.0

# Start the server
./run.sh start

# Open in your browser
open http://localhost:8080
```

### Management

```bash
./run.sh start      # Start the server (background, with log tailing)
./run.sh stop       # Graceful shutdown (30s timeout, then SIGKILL)
./run.sh restart    # Stop + Start
./run.sh status     # Check if the server is running
```

---

## File Dialogs and Downloads

### File dialogs

A `JFileChooser` works without any change. An application can also set client properties on a single
dialog. They are plain strings, so no dependency on Suramadu is needed, and they have no effect
when the application runs on a desktop.

| Client property | Value | Effect |
|---|---|---|
| `webswingFileDialogMode` | `"local"` | the browser's file picker, files of the user's computer |
| | `"server"` | the Swing dialog, files of the server |
| `webswingFileDialogSandbox` | absolute path (`String` or `File`) | the Swing dialog, limited to this server directory and everything below; also reaches a directory outside the transfer folder when `webswing.isolatedFs` is on |
| `webswingUploadAutoApprove` | `Boolean` | confirm the dialog as soon as the upload is complete |

```java
JFileChooser chooser = new JFileChooser();
chooser.putClientProperty("webswingFileDialogSandbox", "/srv/app/reports");
chooser.showOpenDialog(parent);
```

- The sandbox is ignored in `"local"` mode, where no server file is visible anyway.
- If the directory does not exist or the path is relative, the dialog is refused and the reason is
  logged.
- The sandbox limits the dialog, not what the application itself does with `java.io`.

### Downloads

Set in `javascript/suramadu-init.js`, or in the `options` of an embedding page:

| Option | Default | Effect |
|---|---|---|
| `directSave` | `false` | `true`: ask for folder and name with the Save As dialog (Chromium on HTTPS). A message confirms the file. Such files are not in the browser's download list. |
| `openAfterDownload` | `false` | `true`: additionally show PDF, image and text files in a new tab. HTML, SVG and XML are never opened, because their scripts would run inside the session. |

A downloaded file can open in its program by itself, see
[Browser Configuration Tips](#browser-configuration-tips).

---

## Wire Format

Protobuf describes any data for anybody. Swing applications draw the same things again and again: the next table row, the same button, the same colours a little further down. The wire format uses that. Server and browser remember what the connection has seen, both predict the next value in the same way, and only what couldn't be predicted is sent, with an adaptive arithmetic coder. Typical office applications need 16–23% of the bytes of compressed Protobuf.

It is on by default, and applications don't notice it.

**Switch it off** for an application in `suramadu.config`, next to `"enabled"`:

```json
"wireFormat" : false
```

For a single page, `?wire=false` or `?wire=true` in the address overrides the setting. The session summary in the log shows `format=wire` or `format=protobuf`.

- **Protobuf takes over by itself** when the browser or an embedding page doesn't allow WebAssembly, or when a message is damaged. An embedding page with a Content Security Policy has to allow `'wasm-unsafe-eval'` to use the wire format.
- **Reconnects are safe.** Every connection starts with an empty memory, and a checksum in each message detects any difference between the two sides.
- **It costs some computing time:** on average about 0.3 ms per frame in the browser, and 0.25% of a processor core per active user on the server. In a local network, Protobuf stays about 2 ms faster for the largest 5% of the frames.
- **It costs memory:** about 7 MB per session on the server, so 350 MB for 50 users. Consider this in `-Xmx` of the server.
- **Animations and streams of large pictures** would take too long to predict. Such messages are sent as compressed Protobuf until it gets quieter, see `WireBudget`.
- Towards the application, for session recordings and for the mirror view, messages stay Protobuf.

**For developers:** `org.webswing.server.api.services.websocket.wire` (Java) is the server's half. The browser's half is `src/main/assembly/wire-model.ts` (AssemblyScript, compiled to WebAssembly by `npm run wire-wasm`) for the calculations and `javascript/wire` (TypeScript) for the messages. Both halves must calculate exactly the same, so always change them together. `WireGoldenTest` and `npm run wire-test` compare them with a recorded session and are part of the build. The message definitions are generated from the `.proto` files by `npm run wire-schema`.

## Distant Lines

The browser confirms every frame it has drawn. Suramadu doesn't wait for that any more on a distant line: it measures the round trip and keeps as many frames on their way as fit into it, at most 8. A click or a typed letter still needs one round trip, but everything that moves is smooth.

| Line (simulated, the same 48 seconds of work) | Frames before | Frames now | Slowest 5% before | now |
|---|---|---|---|---|
| Local | 435 | 435 | 16 ms | 17 ms |
| Distant: 206 ms, fast | 183 | **436** | 247 ms | 223 ms |
| Distant and slow: 200 ms, 1 Mbit/s | 169 | **412** | 287 ms | 239 ms |
| Near and very slow: 20 ms, 300 kbit/s | 328 | 326 | 107 ms | 119 ms |

- When frames need noticeably longer than the round trip, they are waiting somewhere, and the number is halved. That is why nothing piles up on a slow line or in a slow browser.
- `-Dwebswing.maxFramesInFlight=1` in the `vmArgs` of the application brings back one frame at a time.
- With `compositingWinManager` it is always one frame at a time.

## Fonts

DirectDraw sends the application's fonts to the browser, so text is drawn there. The browser keeps them for later sessions, in its own storage per server address. This works without any setting and without changes to the application. A returning user receives only a short reference; a changed font has a new checksum and is sent again.

- Fonts that weren't used for 90 days are removed, and at most 32 MB are kept.
- Where the browser doesn't allow storage, fonts are sent in every session, as before.
- While a session is mirrored or recorded, fonts are sent completely.

**Smaller first download with WOFF2 (optional).** Put a WOFF2 copy next to the TrueType file configured in `fontConfig`, with the same name: `Roboto-Regular.ttf` and `Roboto-Regular.woff2`. Java keeps using the TrueType file, the browser gets the WOFF2 file, about 35–45% of the size. The tool is part of the `woff2` package:

```bash
woff2_compress Roboto-Regular.ttf
```

Applications that register their fonts themselves can pass both versions: `registerWebFont(byte[] ttf, byte[] woff2)`. Create the WOFF2 file again whenever the TrueType file changes.

## Session Summary in the Log

At the end of each session the server writes one line to `webswing.log`, so a slow or expensive session can be judged afterwards (one line in the log, wrapped here):

```
Session summary [demo_…] app=/demo browser="Chrome-159.0.0.0" duration=1m01s active=0m36s connections=1 format=protobuf
 | sent: messages=638 frames=328 raw=1958.8KB compressed=755.8KB peak=414.3KB/s
 | drawing: raw=855.9KB images: raw=0.0KB fonts: raw=1102.9KB compressed=595.9KB
 | received: messages=1197 raw=32.5KB
 | ms (median/p95/max): total=10/25/295 build=1/3/129 network=5/16/173 browser=3/11/114 slowest at 08:18:50
```

- `active`: seconds with at least one message to the browser.
- `compressed`: size on the wire. With `format=protobuf` it is the size after WebSocket compression, calculated by the server.
- `build`, `network`, `browser`: the application prepares the frame, transfer and waiting in both directions, the browser draws it. They need equal clocks for application and server, which is the case on one host.

It contains sizes and times only, no content. Switch it off with `-Dwebswing.flightRecorder=false` on the server.

## Browser Configuration Tips

### Open downloaded files automatically

A web page cannot start a program such as Excel or LibreOffice, but the browser can do it for every
download of a file type. Users set this once, or administrators preset it for all workstations.
It needs normal downloads: files saved with `directSave: true` skip the browser's download list and
never open by themselves.

| Browser | User: download list, menu of a finished file | Administrator |
|---|---|---|
| Firefox | right-click → *Always Open Similar Files* | policy `Handlers` |
| Chrome | *Always open files of this type* | policies `AutoOpenFileTypes`, `AutoOpenAllowedForURLs` |
| Edge | *Always open files of this type* | policies `AutoOpenFileTypes`, `AutoOpenAllowedForURLs` |
| Safari | not available for Office files, open them from the download list | — |

The program that opens is the one the operating system has assigned to the file type.

**Firefox** reads `policies.json` from `/etc/firefox/policies/` on Linux and from the `distribution`
folder of the Firefox installation on Windows. This applies to downloads from every site:

```json
{
  "policies": {
    "Handlers": {
      "extensions": {
        "xlsx": { "action": "useSystemDefault", "ask": false }
      }
    }
  }
}
```

**Chrome and Edge** use group policies on Windows (*Administrative Templates*). On Linux, put a JSON
file into `/etc/opt/chrome/policies/managed/` or `/etc/opt/edge/policies/managed/`:

```json
{
  "AutoOpenFileTypes": ["xlsx"],
  "AutoOpenAllowedForURLs": ["https://suramadu.example.com"]
}
```

Set both: without `AutoOpenAllowedForURLs`, the file types open from every site. Restart the browser
and check the result at `about:policies` (Firefox), `chrome://policy` or `edge://policy`. Try it on
one workstation before rolling it out.

### Allow new tabs

Links, print previews and `openAfterDownload` open a new tab. If the browser blocks it, allow
pop-ups for the Suramadu address, or preset this with the policy `PopupsAllowedForUrls` (Chrome,
Edge) or `PopupBlocking` (Firefox).

---

## Build Instructions

### Prerequisites

| Tool   | Version |
|--------|---------|
| JDK    | 17+ to run the build, **plus an installed JDK 27** — the `suramadu-app-toolkit-java27` module compiles with a JDK 27 toolchain (auto-detected from installed JDKs) |
| Gradle | 9.+     |
| Git    | 2.x     |

> Node.js and npm are **automatically downloaded** during the build — no manual installation needed.

### Build with Gradle

```bash
# Clone the repository
git clone https://github.com/manticore-projects/suramadu.git
cd suramadu

# Full build
./gradlew clean build

# Build specific modules
./gradlew :suramadu-directdraw:suramadu-directdraw-javascript:build
./gradlew :suramadu-server:suramadu-server-frontend:build
```

### Deploy

```bash
# Extract to your deployment directory
unzip build/dist/suramadu-27.5.0.zip -d /opt/suramadu

# Configure your Swing application
vim /opt/suramadu/suramadu.config

# Start
cd /opt/suramadu && ./run.sh start
```

---

## Upgrading from the WebSwing-named releases

Everything a user or administrator touches now carries the `suramadu` name. Everything that would
break a running deployment — system properties, Java packages, the public API — is unchanged.

| | Before | Now |
|---|---|---|
| Distribution archive | `webswing-<version>.zip` | `suramadu-<version>.zip` |
| Web application | `webswing-server-<version>.war` | `suramadu-server-<version>.war` |
| Application configuration | `webswing.config` | `suramadu.config` |
| Server properties | `webswing.properties` | `suramadu.properties` |
| Gradle modules and jars | `webswing-*` | `suramadu-*` |
| Docker image | — | `manticore-projects/suramadu` |
| System properties | `-Dwebswing.*` | **unchanged** |
| Jetty properties keys | `org.webswing.server.*` | **unchanged** |
| Java packages and API | `org.webswing.*` | **unchanged** |

**No action is required to upgrade.** Existing `webswing.config` and `webswing.properties` files are
still read, so an installation created before the rename keeps working untouched. Rename them when
convenient, or leave them. Where both names are present, the `suramadu.*` files take precedence.

Java packages keep the `org.webswing` namespace deliberately: renaming them would break every
deployment that references a class by name, and would require altering the copyright and licence
notices the AGPL obliges us to preserve. They are internal identifiers, not product names.

---

## Architecture

<p align="center">
  <img src="architecture.svg" alt="Suramadu Architecture" width="800"/>
</p>

**How it works:** The server intercepts Java2D `Graphics2D` paint operations in the child JVM, and streams them over WebSocket to the browser in the [wire format](#wire-format) or as Protocol Buffers. The browser reads and replays the draw commands on an HTML5 Canvas. User input (mouse, keyboard) flows back over the same WebSocket.

---

## Dependency Overview

| Component | Version | Purpose |
|-----------|---------|---------|
| Jetty | 12.1.+  | Embedded HTTP/WebSocket server |
| Jackson | 3.+     | JSON serialization |
| protobuf.js | 7.+     | Protocol Buffers in the browser; the server has its own reader and writer |
| Apache Shiro | 3.+     | Authentication & authorization |
| Log4j 2 | 2.+     | Logging framework |
| SLF4J | 2.+     | Logging facade |
| Webpack | 5.+     | JavaScript bundling |
| TypeScript | 5.+     | Type-safe frontend code |

---

## Attribution

Suramadu is derived from WebSwing v20.2.5, the last release published under the GNU AGPL v3. All credit for the original architecture and implementation belongs to its authors.

Suramadu is not affiliated with, endorsed by, or supported by Webswing Limited or Webswing s.r.o.

## License

This project is licensed under the [GNU Affero General Public License v3.0](https://www.gnu.org/licenses/agpl-3.0.en.html).

---

## Experimental: DirectDraw rendering in a Web Worker (off by default)

Suramadu contains an optional render path that moves DirectDraw decoding and canvas replay off
the browser's main thread into a dedicated Web Worker with an `OffscreenCanvas`. It is
**disabled by default** and should stay that way until the findings below change. This section
records what was measured, what was ruled out, and why it is switched off, so the next attempt
does not start from zero.

### How it works

The worker owns the DirectDraw interpreter, the cumulative constant pool and one `OffscreenCanvas`
per Swing window. Each frame is replayed in the worker and handed back as a transferred
`ImageBitmap`, which the main thread blits into the regular window canvas. Everything that reads
window pixels on the main thread (dirty-rect blits, `moveAction`, `getPixels`, undocking, mirror
view) is unaffected.

| | |
|---|---|
| Enable | append `?ddWorker=true` to the application URL |
| Benchmark | `bench-browser.fish chromium\|firefox 1600 1000 worker` |
| Code | `suramadu-dd-worker.ts`, `suramadu-dd-client.ts`, routing in `suramadu-base.ts` (`initDirectDraw`, `renderInWorker`) |
| Fallback | any worker failure switches the session to main-thread rendering |

Implementation constraints that took effort to find and must be kept:

- **One constant pool.** The server sends every draw constant exactly once. All DirectDraw frames,
  base64 and binary alike, must go to the same interpreter; splitting them between main thread
  and worker corrupts rendering.
- **Copy frame bytes at call time.** `win.directDraw` is a view into the WebSocket buffer; a
  deferred copy can capture a later frame.
- **Serial rendering.** The interpreter is not re-entrant; the worker processes one frame at a time.
- **Start the worker from a Blob URL.** The page CSP allows `worker-src blob:` only.

### Results (October 2026, Linux/X11, AMD RX 570, Mesa 26.2)

Benchmark application `/benchmark`, same window and geometry for every run (controls VECTOR and
IMAGE_FLOOD identical in bytes per frame):

| | Chromium main thread | Chromium worker | Firefox 158 main thread | Firefox 158 worker |
|---|---|---|---|---|
| TEXT_TABLE fps | 18.5 | 19.5 | **27.2** | 0.4 (collapse) |
| TEXT render p50 per KB | 0.53 ms | 0.54 ms | **0.25 ms** | n/a |
| ICON_TABLE fps | 27.3 | 26.8 | 27.8 | 0.3 (collapse) |
| ICON render p95 | 23 ms | 31 ms | 14 ms | n/a |

Firefox worker figures were measured before the ack-timeout fix below; with the fix the session
no longer collapses completely, but it still stalls repeatedly and stays far behind the main thread.

- **Chromium:** no measurable gain. The work moves to another thread but costs the same per KB;
  tails are equal or slightly worse (extra bitmap round trip).
- **Firefox:** the worker is CPU-bound. A profile showed the worker thread **97.8 % busy** in
  software rasterization (`fill`, `fillText`, `drawImage`, plus large `memcpy`), while Firefox's
  accelerated canvas thread (`CanvasRenderer`) sat at **0.6 %**. On the main thread Firefox uses
  accelerated Canvas2D and is the fastest browser; inside the worker the same canvas work runs in
  software, several times slower.

`about:support` reports *Accelerated Canvas2D: available* and `gfx.canvas.remote.allow-offscreen`
is `true`, yet the worker's canvas was not accelerated. Ruled out by experiment, each without
effect:

- `gfx.canvas.accelerated.min-size = 1` (our canvases are created at 1×1 before resizing)
- `gfx.canvas.accelerated.profile-fallback-ratio = 1.0` and `profile-cache-miss-ratio = 1.0`
  (Firefox's per-canvas demotion heuristic)
- font loading in the worker (0.6 % of worker time in the profile)

Why Firefox renders a worker `OffscreenCanvas` in software in this configuration is **not
known**. The machine has no Firefox GPU process (`FEATURE_FAILURE_NO_GPU_PROCESS`), which may be
related; no documentation was found that confirms it.

### Why it is off

1. No gain in Chromium.
2. In Firefox it trades GPU rendering for software rendering: strictly worse.
3. The only remaining argument for it, a free main thread for input during heavy redraws, has not
   been measured; the benchmark scrolls server-side without user input.

### Fixed while investigating (apply to every session, worker or not)

The worker made the client slower, and that exposed three server-side bugs that also hit real
users on slow connections:

- **Constant-id recycling inside a frame** (`LRUDrawConstantPoolCache`, `DrawConstantPool`,
  `WebImage`): nested `DRAW_WEBIMAGE` encodes reset the per-frame overflow guard, so large
  accumulated frames recycled constant ids mid-frame. The browser applies a frame's outer
  constants first and nested ones lazily, so ids resolved to the wrong constant: the UI
  corruption seen on slow connections. Fixed with a per-frame stamp on cache entries: an entry
  used in the current frame is never evicted; the cache grows instead.
- **Ack-timeout cache reset** (`AbstractPaintDispatcher`): after 5 s without a paint ack the
  server reset its constant cache and re-sent everything (fonts included, frames of several MB)
  to the client that was already too slow, a feedback loop that collapsed slow sessions to under
  1 fps. The timeout now re-enables sending without a reset.
- **Cache reset race** (`AbstractPaintDispatcher`): a client `repaint`, resize handshake or
  recording start reset the cache on the event thread, possibly in the middle of an encode on the
  sender thread. Resets are now deferred to the start of the next sender cycle.

### Revisiting

Worth another look when a browser accelerates `OffscreenCanvas` in workers on the target
platform, or when input latency during heavy redraws becomes a measured problem. Verify first
with a Firefox Profiler capture including the *DOM Worker* threads: the `CanvasRenderer` thread
must be busy and the worker must not spend its time in raster code. Then compare
`?ddWorker=true` against the default with `bench-browser.fish`, alternating runs in the same
window, and accept the worker only if it wins in both browsers.

---

<div align="center">

**Maintained by [Manticore Projects](https://manticore-projects.com)**

*Building enterprise financial software for banks and insurances since 2011.*

</div>