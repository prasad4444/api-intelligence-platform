package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.sql.Timestamp;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SEC-02: generic record reads are owner-scoped. A non-ADMIN caller sees
 * only their own rows; legacy rows without an owner are ADMIN-only;
 * integrations are served as the redacted public view; environments are
 * ADMIN-only through the generic endpoints; reviewers still see PENDING
 * approval events. Private-host approvals are ADMIN-only and audited.
 */
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:recordscoping;DB_CLOSE_DELAY=-1",
    "platform.admin-password=record-scoping-test-password",
    "platform.vault-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "platform.seed=true",
  }
)
@AutoConfigureMockMvc
@WithMockUser(
  username = "admin",
  roles = { "ADMIN", "REVIEWER", "DEVELOPER", "TESTER" }
)
class RecordScopingTest {

  @Autowired
  MockMvc mvc;

  @Autowired
  RecordStore store;

  @Autowired
  JdbcTemplate db;

  @Autowired
  ObjectMapper json;

  private String unique(String prefix) {
    return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
  }

  private JsonNode read(String content) throws Exception {
    return json.readTree(content);
  }

  private boolean listContains(String content, String id) throws Exception {
    ArrayNode rows = (ArrayNode) read(content);
    for (JsonNode row : rows) {
      if (id.equals(row.path("id").asText())) return true;
    }
    return false;
  }

  private String postStoryAs(String username, String key) throws Exception {
    var result = mvc.perform(post("/api/records/stories")
        .with(user(username).roles("DEVELOPER"))
        .with(csrf())
        .contentType("application/json")
        .content("{\"key\":\"" + key + "\",\"status\":\"To Do\"}"))
      .andExpect(status().isOk())
      .andReturn();
    return read(result.getResponse().getContentAsString()).path("id").asText();
  }

  @Test
  @Transactional
  void crossUserListAndGetAreDenied() throws Exception {
    String key = unique("ALICE");
    String id = postStoryAs("alice", key);
    assertFalse(id.isBlank());

    var own = mvc.perform(get("/api/records/stories").with(user("alice").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    assertTrue(listContains(own.getResponse().getContentAsString(), id));

    var other = mvc.perform(get("/api/records/stories").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    assertFalse(listContains(other.getResponse().getContentAsString(), id));

    // Cross-user single read is 404 (not 403): existence is not leaked.
    mvc.perform(get("/api/records/stories/" + id).with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isNotFound());
    mvc.perform(get("/api/records/stories/" + id))
      .andExpect(status().isOk());
  }

  @Test
  @Transactional
  void legacyOwnerlessRowsAreAdminOnly() throws Exception {
    // A row created before owner-stamping: no owner / ownerId in the payload.
    String payload = "{\"id\":\"legacy-1\",\"key\":\"LEGACY-1\",\"status\":\"To Do\",\"revision\":1,\"updatedAt\":\"2026-01-01T00:00:00Z\"}";
    db.update("INSERT INTO records (id,kind,revision,payload,updated_at) VALUES(?,?,?,?,?)",
      "legacy-1", "stories", 1, payload, new Timestamp(System.currentTimeMillis()));

    var other = mvc.perform(get("/api/records/stories").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    assertFalse(listContains(other.getResponse().getContentAsString(), "legacy-1"));
    mvc.perform(get("/api/records/stories/legacy-1").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isNotFound());
    mvc.perform(get("/api/records/stories/legacy-1"))
      .andExpect(status().isOk());
  }

  @Test
  @Transactional
  void integrationsAreServedAsPublicView() throws Exception {
    var row = store.parse("{}");
    row.put("id", UUID.randomUUID().toString());
    row.put("provider", "custom");
    row.put("name", "Custom X");
    row.put("baseUrl", "https://example.com");
    row.put("token", "secret-token-value");
    row.put("clientSecret", "shh-client-secret");
    store.save("integrations", row, "admin");
    String id = row.path("id").asText();

    var result = mvc.perform(get("/api/records/integrations").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    String body = result.getResponse().getContentAsString();
    assertFalse(body.contains("secret-token-value"), body);
    assertFalse(body.contains("shh-client-secret"), body);

    var single = mvc.perform(get("/api/records/integrations/" + id).with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    JsonNode view = read(single.getResponse().getContentAsString());
    assertEquals("definition", view.path("kind").asText());
    assertEquals("custom", view.path("provider").asText());
    assertTrue(view.path("token").isMissingNode());
  }

  @Test
  @Transactional
  void environmentsGenericReadIsAdminOnly() throws Exception {
    mvc.perform(get("/api/records/environments").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isForbidden());
    mvc.perform(get("/api/records/environments"))
      .andExpect(status().isOk());
  }

  @Test
  @Transactional
  void reviewerSeesPendingEventsButNotOtherUsersRows() throws Exception {
    var pending = store.parse("{}");
    pending.put("status", "PENDING");
    pending.put("owner", "alice");
    pending.put("requester", "alice");
    pending.put("integrationId", "int-1");
    pending = store.save("events", pending, "alice");
    var done = store.parse("{}");
    done.put("status", "COMPLETED");
    done.put("owner", "alice");
    done.put("requester", "alice");
    done.put("integrationId", "int-1");
    done = store.save("events", done, "alice");

    var reviewer = mvc.perform(get("/api/records/events").with(user("carol").roles("REVIEWER")))
      .andExpect(status().isOk()).andReturn();
    String reviewerBody = reviewer.getResponse().getContentAsString();
    assertTrue(listContains(reviewerBody, pending.path("id").asText()));
    assertFalse(listContains(reviewerBody, done.path("id").asText()));

    var developer = mvc.perform(get("/api/records/events").with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    String developerBody = developer.getResponse().getContentAsString();
    assertFalse(listContains(developerBody, pending.path("id").asText()));
    assertFalse(listContains(developerBody, done.path("id").asText()));

    var owner = mvc.perform(get("/api/records/events").with(user("alice").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    String ownerBody = owner.getResponse().getContentAsString();
    assertTrue(listContains(ownerBody, pending.path("id").asText()));
    assertTrue(listContains(ownerBody, done.path("id").asText()));
  }

  @Test
  @Transactional
  void governanceRunScoresAreFilteredToOwnSpecs() throws Exception {
    var specA = store.save("specs", store.parse("{}").put("name", "Alice API"), "alice");
    var specB = store.save("specs", store.parse("{}").put("name", "Bob API"), "bob");
    var run = store.parse("{}");
    var scores = run.putArray("scores");
    scores.addObject().put("specId", specA.path("id").asText()).put("name", "Alice API").put("score", 80);
    scores.addObject().put("specId", specB.path("id").asText()).put("name", "Bob API").put("score", 90);
    run.put("score", 85);
    run = store.save("governance-runs", run, "admin");
    String runId = run.path("id").asText();

    var bob = mvc.perform(get("/api/records/governance-runs/" + runId).with(user("bob").roles("DEVELOPER")))
      .andExpect(status().isOk()).andReturn();
    JsonNode bobRun = read(bob.getResponse().getContentAsString());
    assertEquals(1, bobRun.path("scores").size());
    assertEquals(specB.path("id").asText(), bobRun.path("scores").get(0).path("specId").asText());
    assertEquals(90, bobRun.path("score").asInt());

    var admin = mvc.perform(get("/api/records/governance-runs/" + runId))
      .andExpect(status().isOk()).andReturn();
    assertEquals(2, read(admin.getResponse().getContentAsString()).path("scores").size());
  }

  @Test
  @Transactional
  void privateHostApprovalIsAdminOnlyAndAudited() throws Exception {
    mvc.perform(post("/api/admin/private-hosts")
        .with(user("bob").roles("DEVELOPER"))
        .with(csrf())
        .contentType("application/json")
        .content("{\"host\":\"db.internal.example\",\"reason\":\"test\"}"))
      .andExpect(status().isForbidden());

    var approved = mvc.perform(post("/api/admin/private-hosts")
        .with(csrf())
        .contentType("application/json")
        .content("{\"host\":\"db.internal.example\",\"reason\":\"internal database\"}"))
      .andExpect(status().isOk()).andReturn();
    assertEquals("db.internal.example",
      read(approved.getResponse().getContentAsString()).path("host").asText());

    var listed = mvc.perform(get("/api/admin/private-hosts"))
      .andExpect(status().isOk()).andReturn();
    assertTrue(listContains(listed.getResponse().getContentAsString(), "private-host:db.internal.example"));

    // Re-approving the same host updates the row instead of failing.
    mvc.perform(post("/api/admin/private-hosts")
        .with(csrf())
        .contentType("application/json")
        .content("{\"host\":\"db.internal.example\",\"reason\":\"still needed\"}"))
      .andExpect(status().isOk());

    var revoked = mvc.perform(delete("/api/admin/private-hosts?host=db.internal.example")
        .with(csrf()))
      .andExpect(status().isOk()).andReturn();
    assertEquals("db.internal.example",
      read(revoked.getResponse().getContentAsString()).path("revoked").asText());

    var auditRows = db.queryForList(
      "SELECT * FROM connection_audit WHERE action='private-host:approve'");
    assertFalse(auditRows.isEmpty(), "approval must be audited");
    assertEquals("admin", String.valueOf(auditRows.get(0).get("ACTOR")));

    // The approvals kind is blocked from the generic record endpoints.
    mvc.perform(get("/api/records/private-host-approvals"))
      .andExpect(status().isBadRequest());
  }
}
