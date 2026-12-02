package com.apiintel.policy;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Thrown when a policy mode refuses an operation server-side. Carries the
 * mode name and a plain-language reason so the refusal is visible (and
 * identical) in logs, API responses, and the UI — never a silent no-op and
 * never button-hiding.
 */
public class PolicyViolationException extends ResponseStatusException {

  private final PolicyMode mode;

  public PolicyViolationException(PolicyMode mode, String detail) {
    super(HttpStatus.FORBIDDEN, "Blocked by policy mode " + mode.name() + ": " + detail);
    this.mode = mode;
  }

  public PolicyMode mode() {
    return mode;
  }
}
