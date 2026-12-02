package com.apiintel.diagnostics;

/**
 * One host's network reachability, broken into the stages that actually
 * fail inside a corporate network. The implementation must use the JVM's
 * default trust material and never install a trust-all manager, never
 * bypass a proxy, and never follow a redirect to an unapproved host —
 * diagnostics observe the network, they do not weaken it.
 */
public interface NetworkProbe {

  record ProbeResult(
      boolean dnsOk,
      String resolvedAddress,
      boolean tcpOk,
      boolean tlsOk,
      Integer httpStatus,
      String failureStage,
      String failureDetail,
      long durationMs) {}

  /** Probes one host: DNS, then TCP :443, then a TLS handshake, then one HTTPS GET. */
  ProbeResult probe(String host);
}
