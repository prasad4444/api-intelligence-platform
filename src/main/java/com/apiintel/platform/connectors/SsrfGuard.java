package com.apiintel.platform.connectors;
import java.net.*;
/** SSRF policy for configurable connector URLs. Private destinations require explicit admin approval flag. */
public final class SsrfGuard {
  private SsrfGuard(){}
  public static URI validate(String url, boolean allowPrivate) {
    URI uri;
    try { uri = URI.create(url); } catch (Exception e) { throw new IllegalArgumentException("invalid URL"); }
    if (!"https".equalsIgnoreCase(uri.getScheme()) && !(allowPrivate && "http".equalsIgnoreCase(uri.getScheme())))
      throw new IllegalArgumentException("connector URL must be https (http only for admin-approved private destinations)");
    String host = uri.getHost();
    if (host == null || host.isBlank()) throw new IllegalArgumentException("connector URL host required");
    if (host.equalsIgnoreCase("metadata.google.internal") || host.equals("169.254.169.254"))
      throw new IllegalArgumentException("cloud metadata destination blocked");
    try {
      for (InetAddress a : InetAddress.getAllByName(host)) {
        if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isMulticastAddress())
          throw new IllegalArgumentException("loopback/link-local destination blocked");
        if (a.isSiteLocalAddress() && !allowPrivate)
          throw new IllegalArgumentException("private destination requires admin-approved policy (allowPrivate=true)");
      }
    } catch (UnknownHostException e) { throw new IllegalArgumentException("connector host cannot be resolved: " + host); }
    return uri;
  }
}
