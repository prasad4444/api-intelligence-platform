package com.apiintel.policy;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * READ_ONLY interceptor tests. The interceptor is the enforcement mechanism
 * for READ_ONLY: with the mode off everything passes, with it on only safe
 * methods and the sign-in/sign-out/CSRF allowlist pass.
 */
class PolicyModeInterceptorTest {

  private final PolicyModeInterceptor permissive =
      new PolicyModeInterceptor(PolicyService.permissive());
  private final PolicyModeInterceptor readOnly =
      new PolicyModeInterceptor(new PolicyService(new PolicyProperties("READ_ONLY")));

  private static MockHttpServletRequest request(String method, String uri) {
    var request = new MockHttpServletRequest(method, uri);
    request.setContextPath("");
    return request;
  }

  @Test
  void modeOffAllowsMutations() throws Exception {
    assertTrue(permissive.preHandle(request("POST", "/api/records/tests"), new MockHttpServletResponse(), null));
    assertTrue(permissive.preHandle(request("DELETE", "/api/connections/1"), new MockHttpServletResponse(), null));
  }

  @Test
  void modeOnAllowsSafeMethods() throws Exception {
    var response = new MockHttpServletResponse();
    assertTrue(readOnly.preHandle(request("GET", "/api/records/tests"), response, null));
    assertTrue(readOnly.preHandle(request("HEAD", "/api/policy/modes"), response, null));
    assertTrue(readOnly.preHandle(request("OPTIONS", "/api/chat/conversations"), response, null));
    assertTrue(readOnly.preHandle(request("GET", "/api/diagnostics/network"), response, null));
  }

  @Test
  void modeOnAllowsSignInSignOutAndCsrf() throws Exception {
    var response = new MockHttpServletResponse();
    assertTrue(readOnly.preHandle(request("POST", "/api/login"), response, null));
    assertTrue(readOnly.preHandle(request("POST", "/api/logout"), response, null));
    assertTrue(readOnly.preHandle(request("GET", "/api/csrf"), response, null));
  }

  @Test
  void modeOnRefusesMutatingApiCallsWith403NamingTheMode() throws Exception {
    for (String uri : new String[]{
        "/api/records/tests", "/api/studio/sessions", "/api/chat/conversations/1/send",
        "/api/connections/1/test", "/api/policy/modes"}) {
      var response = new MockHttpServletResponse();
      assertFalse(readOnly.preHandle(request("POST", uri), response, null), uri);
      assertEquals(403, response.getStatus());
      assertTrue(response.getErrorMessage().contains("READ_ONLY"), uri);
    }
    var delete = new MockHttpServletResponse();
    assertFalse(readOnly.preHandle(request("DELETE", "/api/records/tests/1"), delete, null));
    assertEquals(403, delete.getStatus());
  }

  @Test
  void modeOnRefusesPasswordResetBecauseItMutates() throws Exception {
    // Deliberate: changing a password is a mutation. Admin-assisted reset
    // remains the path while READ_ONLY is active.
    var forgot = new MockHttpServletResponse();
    assertFalse(readOnly.preHandle(request("POST", "/api/auth/forgot-password"), forgot, null));
    assertEquals(403, forgot.getStatus());
    var reset = new MockHttpServletResponse();
    assertFalse(readOnly.preHandle(request("POST", "/api/auth/reset-password"), reset, null));
    assertEquals(403, reset.getStatus());
  }
}
