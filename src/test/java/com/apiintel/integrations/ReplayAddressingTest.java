package com.apiintel.integrations;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.jira.JiraService;
import com.apiintel.network.NetworkGuard;
import com.apiintel.security.PlatformUserService;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * D3 + D11: replay addresses the exact stored body/cookies for the saved
 * capture (bodyRef/cookieRef), never the first vault entry of the
 * connection; set-cookie responses dedup by (name, domain, path),
 * honour expiry, and preserve the response's own path/domain.
 */
class ReplayAddressingTest {

  static final JsonNodeFactory J = JsonNodeFactory.instance;
  static final ObjectMapper JSON = new ObjectMapper();

  WireMockServer server;
  JdbcTemplate db;
  RecordStore store;
  Vault vault;
  PlatformUserService users;
  IntegrationService integrations;
  ConnectionService connections;
  ApprovedHosts approved;
  ReplayService replay;
  String aliceId;
  ObjectNode connection;

  @BeforeEach
  void setup() {
    server = new WireMockServer(0);
    server.start();
    String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
    db = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    store = new RecordStore(db, JSON);
    vault = new Vault(db, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    users = new PlatformUserService(db,
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
    users.bootstrap("admin-password-1", "developer-password-1", "reviewer-password-1");
    aliceId = String.valueOf(users.create("alice", "alice-password-1", "Alice", List.of("DEVELOPER"), true).get("id"));
    var guard = org.mockito.Mockito.mock(NetworkGuard.class);
    org.mockito.Mockito.when(guard.validate(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(a -> java.net.URI.create(a.getArgument(0)));
    approved = new ApprovedHosts(store, guard, "", "localhost,127.0.0.1", "http://localhost:18080");
    integrations = new IntegrationService(store, vault, guard, approved, "http://localhost:18080");
    connections = new ConnectionService(store, vault, users, integrations, approved,
        org.mockito.Mockito.mock(com.apiintel.audit.AuditService.class));
    var jira = new JiraService(store, connections, integrations,
        new com.apiintel.oauth.TokenRefresher(store, vault, approved));
    integrations.setPersonalExecutors(List.of(jira));
    replay = new ReplayService(store, vault, connections, approved);

    connection = J.objectNode();
    connection.put("id", "conn1");
    connection.put("ownerId", aliceId);
    connection.put("owner", "alice");
    connection.put("state", "CONNECTED");
    connection.put("provider", "custom");
    connection.put("name", "App");
    connection.put("baseUrl", server.baseUrl());
    connection.put("authType", "NONE");
    connection.put("revision", 1);
    store.save("connections", connection, "alice");
  }

  @AfterEach
  void cleanup() {
    server.stop();
  }

  private String saveCapture(String path, String bodyRef, String body, String cookieRef, String cookie) {
    if (bodyRef != null) vault.putScoped(aliceId, "conn1", bodyRef, body);
    if (cookieRef != null) vault.putScoped(aliceId, "conn1", cookieRef, cookie);
    var record = J.objectNode();
    record.put("owner", "alice");
    record.put("ownerId", aliceId);
    record.put("connectionId", "conn1");
    record.put("connectionRevision", 1);
    record.put("method", "POST");
    record.put("url", server.baseUrl() + path);
    record.put("idempotent", false);
    if (bodyRef != null) {
      record.put("bodyRef", bodyRef);
      record.put("bodyStored", true);
    }
    if (cookieRef != null) {
      record.put("cookieRef", cookieRef);
      record.put("hasCookies", true);
    }
    return store.save("captured-requests", record, "alice").path("id").asText();
  }

  private ObjectNode replayInput() {
    return JSON.createObjectNode().put("confirmNonIdempotent", true);
  }

  @Test
  void replaySendsEachCapturesOwnBodyAndCookies() {
    server.stubFor(post(urlEqualTo("/one")).willReturn(okJson("{\"ok\":true}")));
    server.stubFor(post(urlEqualTo("/two")).willReturn(okJson("{\"ok\":true}")));
    String one = saveCapture("/one", "capture-body-11111111-1111-1111-1111-111111111111",
        "{\"prompt\":\"one\"}", "capture-cookie-11111111-1111-1111-1111-111111111111", "session=one");
    String two = saveCapture("/two", "capture-body-22222222-2222-2222-2222-222222222222",
        "{\"prompt\":\"two\"}", "capture-cookie-22222222-2222-2222-2222-222222222222", "session=two");

    var resultTwo = replay.replay(two, replayInput(), "alice");
    assertNull(resultTwo.path("error").asText(null));
    server.verify(postRequestedFor(urlEqualTo("/two"))
        .withRequestBody(equalToJson("{\"prompt\":\"two\"}"))
        .withHeader("Cookie", equalTo("session=two")));

    var resultOne = replay.replay(one, replayInput(), "alice");
    assertNull(resultOne.path("error").asText(null));
    server.verify(postRequestedFor(urlEqualTo("/one"))
        .withRequestBody(equalToJson("{\"prompt\":\"one\"}"))
        .withHeader("Cookie", equalTo("session=one")));
  }

  @Test
  void setCookieDedupsByNameDomainPath() throws Exception {
    server.stubFor(post(urlEqualTo("/a"))
        .willReturn(okJson("{\"ok\":true}")
            .withHeader("Set-Cookie", "session=one; Path=/app")));
    String capture = saveCapture("/a", null, null, null, null);
    replay.replay(capture, replayInput(), "alice");

    server.resetAll();
    server.stubFor(post(urlEqualTo("/a"))
        .willReturn(okJson("{\"ok\":true}")
            .withHeader("Set-Cookie", "session=two; Path=/app")));
    replay.replay(capture, replayInput(), "alice");

    var session = JSON.readTree(vault.getScoped(aliceId, "conn1", "session"));
    var cookies = session.path("cookies");
    assertEquals(1, cookies.size(), "the second set-cookie must replace, not accumulate");
    assertEquals("two", cookies.get(0).path("value").asText());
    assertEquals("/app", cookies.get(0).path("path").asText());
  }

  @Test
  void expiredSetCookieIsDroppedAndMaxAgeZeroDeletes() throws Exception {
    server.stubFor(post(urlEqualTo("/a"))
        .willReturn(okJson("{\"ok\":true}")
            .withHeader("Set-Cookie",
                "session=one; Path=/",
                "stale=gone; Expires=Wed, 21 Oct 2015 07:28:00 GMT; Path=/")));
    String capture = saveCapture("/a", null, null, null, null);
    replay.replay(capture, replayInput(), "alice");
    var session = JSON.readTree(vault.getScoped(aliceId, "conn1", "session"));
    assertEquals(1, session.path("cookies").size(), "the expired cookie must not be stored");
    assertEquals("session", session.path("cookies").get(0).path("name").asText());

    server.resetAll();
    server.stubFor(post(urlEqualTo("/a"))
        .willReturn(okJson("{\"ok\":true}")
            .withHeader("Set-Cookie", "session=; Max-Age=0; Path=/")));
    replay.replay(capture, replayInput(), "alice");
    var afterDelete = JSON.readTree(vault.getScoped(aliceId, "conn1", "session"));
    assertEquals(0, afterDelete.path("cookies").size(), "Max-Age=0 must delete the stored cookie");
  }

  @Test
  void responsePathAndDomainArePreserved() throws Exception {
    server.stubFor(post(urlEqualTo("/a"))
        .willReturn(okJson("{\"ok\":true}")
            .withHeader("Set-Cookie", "pref=dark; Path=/settings; Domain=127.0.0.1")));
    String capture = saveCapture("/a", null, null, null, null);
    replay.replay(capture, replayInput(), "alice");
    var session = JSON.readTree(vault.getScoped(aliceId, "conn1", "session"));
    assertEquals("/settings", session.path("cookies").get(0).path("path").asText());
    assertEquals("127.0.0.1", session.path("cookies").get(0).path("domain").asText());
  }
}
