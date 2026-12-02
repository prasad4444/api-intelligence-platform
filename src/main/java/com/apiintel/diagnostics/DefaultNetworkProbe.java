package com.apiintel.diagnostics;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.springframework.stereotype.Component;

/**
 * Real network probe. The TCP, TLS, and HTTP stages each have a hard
 * timeout, and every stage stops the probe at the first failure so the
 * report says <em>where</em> it broke. DNS has no per-call timeout in the
 * JDK, so the caller bounds the whole probe (the diagnostics service caps
 * each host at 15 seconds).
 *
 * <p>Security: the TLS handshake uses the JVM default
 * {@link SSLSocketFactory} (the configured truststore, plus
 * {@code NODE_EXTRA_CA_CERTS} where the Playwright/Node side honours it);
 * there is deliberately no trust-all fallback. The HTTP step issues a
 * single GET to {@code https://<host>/} with redirects disabled and the
 * body discarded — any HTTP status proves reachability, including
 * 401/403/404 from hosts that need auth.
 */
@Component
public class DefaultNetworkProbe implements NetworkProbe {

  static final int TCP_TIMEOUT_MS = 3_000;
  static final int TLS_TIMEOUT_MS = 5_000;
  static final int HTTP_TIMEOUT_MS = 5_000;

  @Override
  public ProbeResult probe(String host) {
    long started = System.currentTimeMillis();
    String resolved = "";
    try {
      InetAddress[] addresses;
      try {
        addresses = InetAddress.getAllByName(host);
      } catch (Exception e) {
        return fail(started, "", false, false, false, null, "dns", e);
      }
      if (addresses.length == 0) {
        return fail(started, "", false, false, false, null, "dns",
            new IllegalStateException("DNS returned no addresses"));
      }
      resolved = addresses[0].getHostAddress();

      try (Socket socket = new Socket()) {
        socket.connect(new InetSocketAddress(host, 443), TCP_TIMEOUT_MS);
      } catch (Exception e) {
        return fail(started, resolved, true, false, false, null, "tcp", e);
      }

      SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
      try (Socket plain = new Socket()) {
        plain.connect(new InetSocketAddress(host, 443), TCP_TIMEOUT_MS);
        try (SSLSocket tls = (SSLSocket) factory.createSocket(plain, host, 443, true)) {
          tls.setSoTimeout(TLS_TIMEOUT_MS);
          tls.startHandshake();
        }
      } catch (Exception e) {
        return fail(started, resolved, true, true, false, null, "tls", e);
      }

      int status;
      try {
        HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(HTTP_TIMEOUT_MS))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
        HttpResponse<Void> response = client.send(
            HttpRequest.newBuilder(URI.create("https://" + host + "/"))
                .timeout(Duration.ofMillis(HTTP_TIMEOUT_MS))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.discarding());
        status = response.statusCode();
      } catch (Exception e) {
        return fail(started, resolved, true, true, true, null, "http", e);
      }
      return new ProbeResult(true, resolved, true, true, status, "", "",
          System.currentTimeMillis() - started);
    } catch (Exception e) {
      return fail(started, resolved, false, false, false, null, "unknown", e);
    }
  }

  private static ProbeResult fail(long started, String resolved, boolean dns, boolean tcp,
      boolean tls, Integer status, String stage, Exception e) {
    String detail = e.getClass().getSimpleName()
        + (e.getMessage() == null || e.getMessage().isBlank() ? "" : ": " + e.getMessage());
    if (detail.length() > 200) detail = detail.substring(0, 200);
    return new ProbeResult(dns, resolved, tcp, tls, status, stage, detail,
        System.currentTimeMillis() - started);
  }
}
