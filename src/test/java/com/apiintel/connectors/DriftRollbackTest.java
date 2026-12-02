package com.apiintel.connectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.activity.ActivityLog;
import com.apiintel.audit.AuditService;
import com.apiintel.integrations.ApprovedHosts;
import com.apiintel.integrations.ConnectionService;
import com.apiintel.integrations.IntegrationService;
import com.apiintel.jira.JiraService;
import com.apiintel.network.NetworkGuard;
import com.apiintel.security.PlatformUserService;
import com.apiintel.security.Vault;
import com.apiintel.splunk.SplunkClient;
import com.apiintel.splunk.SplunkService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * D5 + D7 (Scenario Q target): schemaHash is the shape hash of a sample
 * response — never of the schema document; a SUPERSEDED version can be
 * re-activated in one click; activations and drift acknowledgements are
 * audited in V7.
 */
class DriftRollbackTest {

  static final JsonNodeFactory J = JsonNodeFactory.instance;
  static final ObjectMapper JSON = new ObjectMapper();

  JdbcTemplate db;
  RecordStore store;
  Vault vault;
  PlatformUserService users;
  IntegrationService integrations;
  ConnectionService connections;
  ConnectorService connectors;
  AuditService audit;
  DriftMonitor drift;
  ObjectNode connection;

  @BeforeEach
  void setup() {
    String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
    db = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    store = new RecordStore(db, JSON);
    vault = new Vault(db, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    users = new PlatformUserService(db,
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
    users.bootstrap("admin-password-1", "developer-password-1", "reviewer-password-1");
    String aliceId = String.valueOf(
        users.create("alice", "alice-password-1", "Alice", List.of("DEVELOPER"), true).get("id"));
    var guard = org.mockito.Mockito.mock(NetworkGuard.class);
    org.mockito.Mockito.when(guard.validate(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(a -> java.net.URI.create(a.getArgument(0)));
    var approved = new ApprovedHosts(store, guard, "", "", "http://localhost:18080");
    integrations = new IntegrationService(store, vault, guard, approved, "http://localhost:18080");
    connections = new ConnectionService(store, vault, users, integrations, approved,
        org.mockito.Mockito.mock(AuditService.class));
    var activity = new ActivityLog(db);
    var jira = new JiraService(store, connections, integrations,
        new com.apiintel.oauth.TokenRefresher(store, vault, approved));
    var github = new GithubService(store, connections, integrations);
    integrations.setPersonalExecutors(List.of(jira, github));
    drift = new DriftMonitor(store, activity);
    org.springframework.test.util.ReflectionTestUtils.setField(integrations, "driftMonitor", drift);
    var splunk = new SplunkService(store, connections, users, vault, new SplunkClient(vault, approved));
    var notify = new com.apiintel.notify.NotifyService(db, store, vault, users, approved, null, "");
    var alerts = new com.apiintel.alerts.AlertService(store, db, users, notify);
    var reports = new com.apiintel.reports.ReportService(store, connections, users, splunk, db, List.of(alerts));
    connectors = new ConnectorService(store, connections, users, integrations, db, github);
    connectors.wire(reports, alerts, null, jira, splunk);
    audit = mock(AuditService.class);
    connectors.audit(audit);

    connection = J.objectNode();
    connection.put("id", "conn1");
    connection.put("ownerId", aliceId);
    connection.put("owner", "alice");
    connection.put("state", "CONNECTED");
    connection.put("provider", "custom");
    connection.put("name", "App");
    connection.put("baseUrl", "https://app.example.com");
    connection.put("revision", 1);
    store.save("connections", connection, "alice");
  }

  private ObjectNode sample(String answer) throws Exception {
    return (ObjectNode) JSON.readTree("{\"answer\":\"" + answer + "\",\"count\":3}");
  }

  private ObjectNode configWithChatPath(String path) {
    return J.objectNode().put("chatPath", path).put("aiMethod", "POST");
  }

  @Test
  void sampleResponseDefinesTheSchemaHash() throws Exception {
    var input = J.objectNode();
    input.set("config", configWithChatPath("/v1/chat"));
    input.set("sampleResponse", sample("hello"));
    var version = connectors.saveVersion("conn1", input, "alice");
    assertEquals(DriftMonitor.shapeHash(sample("hello")), version.path("schemaHash").asText());
    assertEquals("sample", version.path("schemaHashSource").asText());
    // The same shape with different values hashes the same; a different
    // shape hashes differently — values never enter the digest.
    assertEquals(DriftMonitor.shapeHash(sample("different")),
        version.path("schemaHash").asText());
    assertNotEquals(DriftMonitor.shapeHash(JSON.readTree("{\"other\":1}")),
        version.path("schemaHash").asText());
  }

  @Test
  void schemaDocumentIsNoLongerHashed() {
    var config = configWithChatPath("/v1/chat");
    config.set("responseSchema", J.objectNode().put("type", "object")
        .set("properties", J.objectNode().put("answer", J.objectNode().put("type", "string"))));
    var input = J.objectNode();
    input.set("config", config);
    var version = connectors.saveVersion("conn1", input, "alice");
    assertEquals("", version.path("schemaHash").asText());
    assertEquals("none", version.path("schemaHashSource").asText());
  }

  @Test
  void probeResponseDefinesTheSchemaHash() throws Exception {
    var config = configWithChatPath("/v1/chat");
    config.set("lastProbeResponse", sample("probe"));
    var input = J.objectNode();
    input.set("config", config);
    var version = connectors.saveVersion("conn1", input, "alice");
    assertEquals(DriftMonitor.shapeHash(sample("probe")), version.path("schemaHash").asText());
    assertEquals("probe", version.path("schemaHashSource").asText());
  }

  @Test
  void supersededVersionCanBeReactivatedAsRollback() throws Exception {
    var v1 = saveValidatedVersion("/v1/chat", "hello");
    var v2 = saveValidatedVersion("/v2/chat", "hello");
    connectors.activate(v1.path("id").asText(), "alice");
    connectors.activate(v2.path("id").asText(), "alice");
    assertEquals("SUPERSEDED",
        store.get("connector-versions", v1.path("id").asText()).path("status").asText());
    // One-click rollback: re-activate the superseded version directly.
    var rolledBack = connectors.activate(v1.path("id").asText(), "alice");
    assertEquals("ACTIVE", rolledBack.path("status").asText());
    assertTrue(rolledBack.hasNonNull("reactivatedAt"));
    assertEquals("SUPERSEDED",
        store.get("connector-versions", v2.path("id").asText()).path("status").asText());
    // The rollback was audited in V7.
    verify(audit).record(eq("alice"), eq("connector:activate"), anyString(), eq("conn1"),
        eq("success"), argThat(reason -> reason.contains("Re-activated")));
  }

  @Test
  void activationIsAudited() throws Exception {
    var v1 = saveValidatedVersion("/v1/chat", "hello");
    connectors.activate(v1.path("id").asText(), "alice");
    verify(audit).record(eq("alice"), eq("connector:activate"), anyString(), eq("conn1"),
        eq("success"), argThat(reason -> reason.contains("Activated connector version v1")));
  }

  @Test
  void driftDetectedOnShapeChangeAndAcknowledged() throws Exception {
    // Activate a version whose hash comes from a sample, then call with a
    // differently-shaped response: drift must fire with both hashes kept.
    var v1 = saveValidatedVersion("/v1/chat", "hello");
    connectors.activate(v1.path("id").asText(), "alice");
    var config = connections.getOwned("conn1", "alice");
    drift.onSuccess(config, JSON.readTree("{\"completely\":\"different\",\"shape\":true}"));
    var drifted = connections.getOwned("conn1", "alice");
    assertTrue(drifted.path("driftDetected").asBoolean());
    assertEquals("DEGRADED", drifted.path("health").asText());
    assertFalse(drifted.path("driftExpectedHash").asText().isBlank());
    assertFalse(drifted.path("driftActualHash").asText().isBlank());
    assertNotEquals(drifted.path("driftExpectedHash").asText(), drifted.path("driftActualHash").asText());

    var cleared = connectors.acknowledgeDrift("conn1", "alice");
    assertFalse(cleared.path("driftDetected").asBoolean());
    assertEquals("OK", cleared.path("health").asText());
    assertTrue(cleared.hasNonNull("driftClearedAt"));
    verify(audit).record(eq("alice"), eq("connector:drift-acknowledged"), anyString(), eq("conn1"),
        eq("success"), anyString());
  }

  @Test
  void matchingShapeDoesNotFlagDrift() throws Exception {
    var v1 = saveValidatedVersion("/v1/chat", "hello");
    connectors.activate(v1.path("id").asText(), "alice");
    var config = connections.getOwned("conn1", "alice");
    drift.onSuccess(config, sample("a totally different answer value"));
    assertFalse(connections.getOwned("conn1", "alice").path("driftDetected").asBoolean());
  }

  private ObjectNode saveValidatedVersion(String chatPath, String answer) throws Exception {
    var input = J.objectNode();
    input.set("config", configWithChatPath(chatPath));
    input.set("sampleResponse", sample(answer));
    var version = connectors.saveVersion("conn1", input, "alice");
    return connectors.markValidated(version.path("id").asText(), "alice");
  }
}
