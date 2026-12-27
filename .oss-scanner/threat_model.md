# Threat model

## What this project does and where untrusted input enters
Suramadu serves Java Swing/JavaFX desktop applications to a web browser: the server (WAR on
Jetty) spawns one application JVM per session and relays rendering and input over WebSocket.
Deployments are typically authenticated intranet installations at banks; treat everything
coming from the browser as untrusted, including from authenticated users (no user may reach
another user's session, the host filesystem or the server JVM).

Untrusted input enters via:
- HTTP handlers: `WebswingServlet`, `GlobalUrlHandler`, REST handlers (`services/rest`),
  static/web resource handlers (`services/resources`) - path traversal, header/CRLF injection
- WebSocket connections (`services/websocket`): Browser, Primary, Mirror, AdminConsole
  connections and the protobuf messages in `suramadu-app-toolkit/src/main/protobuf`, decoded by
  `ProtoReader` and `ProtoMapper`
- File transfer (`services/files`): multipart upload to `file` (instanceId + files[]),
  downloads, local/server file-dialog modes
- Authentication / tokens: `suramadu-server-security`, JWT handling (`jwt.proto`), login session token claims
- Clipboard, keyboard and paste events forwarded into the application JVM
- Browser side: `suramadu-server-frontend` and `suramadu-directdraw-javascript` render
  server-supplied content into the DOM/canvas (XSS, DOMPurify bypass)
- Server <-> application JVM channel (deserialization, IPC messages)

## Components that matter most / least
- Most: suramadu-server-* (api, security, war, common), suramadu-app-toolkit message
  handling, server frontend TypeScript
- Medium: suramadu-directdraw (JS renderer, Swing encoder), suramadu-app-services
- Least: suramadu-benchmark, suramadu-assembly, build scripts, buildSrc
- The application served inside the session is out of scope; Suramadu is responsible for
  isolating it, not for its logic.
- AdminConsole was removed upstream before the fork; remaining AdminConsole code paths are
  leftovers - report anything reachable through them.

## How to exercise it
- Build/test offline: `./gradlew --offline test $GRADLE_TOOLCHAINS`
- Tests: `suramadu-server/*/src/test`, `suramadu-app-services/src/test`,
  `suramadu-directdraw/*/src/test`
- Built WAR/distribution: `build/dist/`, `suramadu-server/suramadu-server-war/build/`

## How you rate severity
- Critical: unauthenticated RCE, deserialization to RCE, authentication bypass
- High: authenticated RCE on the server JVM, cross-session access (reading/injecting into
  another user's session), arbitrary file read/write outside the configured roots, stored XSS
- Medium: reflected XSS, CRLF/header injection, CSRF, information disclosure of config/tokens
- Low: DoS needing an authenticated session; missing hardening headers

## Anything to leave alone
- Third-party dependencies and node_modules (report only if Suramadu misuses them)
- Build-time-only tooling (Webpack, npm, Gradle plugins) not shipped in the WAR
- Issues only present in WebSwing vendor releases after v20.2.5
