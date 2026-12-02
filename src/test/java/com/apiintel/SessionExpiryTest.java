package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.notify.NotifyService;
import com.apiintel.reports.ReportService;
import com.apiintel.schedule.ScheduleService;
import com.apiintel.schedule.SchedulerEngine;
import com.apiintel.security.PlatformUserService;
import com.apiintel.session.SessionManager;
import com.apiintel.splunk.SplunkClient;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Scenario C (§14/§47): a scheduler run whose credentials expire pauses
 * for re-authentication (WAITING_FOR_LOGIN) instead of burning retries
 * and going DEAD — and resumes safely after the owner reconnects.
 * Real SchedulerEngine + ScheduleService over H2; ReportService and
 * NotifyService are mocked (the report path is not under test here).
 */
class SessionExpiryTest {

  JdbcTemplate db;
  RecordStore store;
  PlatformUserService users;
  ReportService reports;
  NotifyService notify;
  ScheduleService schedules;
  SchedulerEngine engine;
  SessionManager sessions;
  String aliceId;

  @BeforeEach
  void setup() {
    db = new JdbcTemplate(new DriverManagerDataSource(
      "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""
    ));
    db.execute("CREATE TABLE records(id varchar primary key,kind varchar,revision int,payload clob,updated_at timestamp)");
    db.execute("CREATE TABLE revisions(id varchar,revision int,payload clob,changed_at timestamp,primary key(id,revision))");
    db.execute("CREATE TABLE secrets(name varchar primary key,ciphertext clob)");
    db.execute("CREATE TABLE scoped_secrets(owner_id varchar,connection_id varchar,name varchar,ciphertext clob,primary key(owner_id,connection_id,name))");
    db.execute("CREATE TABLE platform_users(id varchar primary key,username varchar unique,password_hash varchar,display_name varchar,roles varchar,enabled boolean,email varchar,password_updated_at varchar,created_at timestamp,updated_at timestamp)");
    db.execute("CREATE TABLE schedules(id varchar(64) primary key,owner_id varchar(64) not null,report_id varchar(64) not null,kind varchar(32) not null,expr varchar(255) not null default '',zone varchar(64) not null default 'UTC',status varchar(32) not null default 'ACTIVE',missed_policy varchar(32) not null default 'RUN_ONCE',max_catchup int not null default 5,retry_limit int not null default 3,backoff_base_s int not null default 30,deadline_s int not null default 600,next_run_at varchar(64),last_success_at varchar(64),last_error varchar(2000) not null default '',created_at varchar(64) not null,updated_at varchar(64) not null)");
    db.execute("CREATE TABLE schedule_runs(id varchar(64) primary key,schedule_id varchar(64) not null,owner_id varchar(64) not null,execution_key varchar(255) not null unique,planned_at varchar(64) not null,attempt int not null default 0,status varchar(32) not null default 'QUEUED',next_attempt_at varchar(64),lease_owner varchar(64),lease_expires_at varchar(64),started_at varchar(64),finished_at varchar(64),error varchar(2000) not null default '',snapshot_id varchar(64))");
    store = new RecordStore(db, new ObjectMapper());
    users = new PlatformUserService(db, new BCryptPasswordEncoder());
    users.bootstrap("admin-password-1", "developer-password-1", "reviewer-password-1");
    aliceId = String.valueOf(users.create("alice", "alice-password-1", "Alice", List.of("DEVELOPER"), true).get("id"));
    users.create("bob", "bob-password-12", "Bob", List.of("DEVELOPER"), true);
    reports = mock(ReportService.class);
    notify = mock(NotifyService.class);
    schedules = new ScheduleService(db, users, reports);
    engine = new SchedulerEngine(db, schedules, reports, users, store, true);
    engine.setNotify(notify);
    sessions = new SessionManager(schedules);
  }

  private void seedSchedule(String scheduleId) {
    String now = Instant.now().toString();
    db.update("INSERT INTO schedules(id,owner_id,report_id,kind,expr,zone,status,missed_policy,"
        + "max_catchup,retry_limit,backoff_base_s,deadline_s,next_run_at,last_error,created_at,updated_at)"
        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        scheduleId, aliceId, "rep-1", "DAILY", "09:00", "UTC", "ACTIVE", "RUN_ONCE",
        5, 3, 30, 600, Instant.now().plusSeconds(3600).toString(), "", now, now);
  }

  private void seedRun(String runId, String scheduleId, String status, int attempt) {
    db.update("INSERT INTO schedule_runs(id,schedule_id,owner_id,execution_key,planned_at,attempt,status)"
        + " VALUES(?,?,?,?,?,?,?)",
        runId, scheduleId, aliceId, scheduleId + "|" + runId,
        Instant.now().toString(), attempt, status);
  }

  private void lease(String runId, int attempt) {
    db.update("UPDATE schedule_runs SET status='LEASED',attempt=? WHERE id=?", attempt, runId);
  }

  @Test
  void expiredCredentialsPauseInsteadOfDead() {
    seedSchedule("sched-1");
    seedRun("run-1", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new SplunkClient.SplunkException(401, "SPLUNK_AUTH",
        "Splunk authentication failed (reconnect required)"));

    engine.execute("run-1");

    var run = schedules.runById("run-1");
    assertEquals("WAITING_FOR_LOGIN", run.path("status").asText());
    assertTrue(run.path("error").asText().contains("CREDENTIALS_EXPIRED"), run.path("error").asText());
    assertEquals(1, run.path("attempt").asInt(), "no retry budget burned on an expired credential");
    verify(notify).notifyOnce(eq(aliceId), eq("schedule-credential|sched-1"),
      eq("Schedule credentials expired"), anyString());
    // The paused run is not claimable: the next tick must not retry it.
    assertEquals(0, engine.tick());
    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-1").path("status").asText());
  }

  @Test
  void permissionRevokedAlsoPauses() {
    seedSchedule("sched-1");
    seedRun("run-1", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new SplunkClient.SplunkException(403, "SPLUNK_PERMISSION",
        "Splunk permission denied: user lacks capability"));

    engine.execute("run-1");

    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-1").path("status").asText());
    assertTrue(schedules.runById("run-1").path("error").asText().contains("ACCESS_REVOKED"));
  }

  @Test
  void resumeAfterReauthRunsToSuccess() {
    seedSchedule("sched-1");
    seedRun("run-1", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new SplunkClient.SplunkException(401, "SPLUNK_AUTH",
        "Splunk authentication failed (reconnect required)"));
    engine.execute("run-1");
    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-1").path("status").asText());

    // Owner reconnects, then resumes: re-queued with a fresh retry budget.
    var resumed = sessions.resumeRun("run-1", "alice");
    assertEquals("QUEUED", resumed.path("status").asText());
    assertEquals(0, resumed.path("attempt").asInt());
    assertEquals("", resumed.path("error").asText());

    // The scheduler picks it up and execution-time revalidation passes.
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenReturn(store.parse("{}").put("id", "snap-1"));
    lease("run-1", 1);
    engine.execute("run-1");
    var run = schedules.runById("run-1");
    assertEquals("SUCCEEDED", run.path("status").asText());
    assertEquals("snap-1", run.path("snapshotId").asText());
  }

  @Test
  void nonCredentialFailureStillRetriesThenDead() {
    seedSchedule("sched-1");
    seedRun("run-2", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new RuntimeException("boom"));

    engine.execute("run-2");
    var retried = schedules.runById("run-2");
    assertEquals("QUEUED", retried.path("status").asText(), "ordinary failures still retry");
    assertTrue(retried.path("error").asText().contains("EXECUTION_FAILED"));

    lease("run-2", 4);
    engine.execute("run-2");
    assertEquals("DEAD", schedules.runById("run-2").path("status").asText());
  }

  @Test
  void resumeRefusesNonWaitingRunAndOtherOwner() {
    seedSchedule("sched-1");
    seedRun("run-1", "sched-1", "QUEUED", 0);
    assertThrows(IllegalArgumentException.class, () -> sessions.resumeRun("run-1", "alice"));

    seedRun("run-2", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new SplunkClient.SplunkException(401, "SPLUNK_AUTH", "expired"));
    engine.execute("run-2");
    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-2").path("status").asText());
    // Another user cannot resume alice's paused run.
    assertThrows(Exception.class, () -> sessions.resumeRun("run-2", "bob"));
    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-2").path("status").asText());
  }

  @Test
  void resumeRefusesPausedSchedule() {
    seedSchedule("sched-1");
    seedRun("run-1", "sched-1", "LEASED", 1);
    when(reports.run(anyString(), any(Instant.class), anyString(), eq("alice")))
      .thenThrow(new SplunkClient.SplunkException(401, "SPLUNK_AUTH", "expired"));
    engine.execute("run-1");
    schedules.pause("sched-1", "alice");
    assertThrows(IllegalArgumentException.class, () -> sessions.resumeRun("run-1", "alice"));
    assertEquals("WAITING_FOR_LOGIN", schedules.runById("run-1").path("status").asText());
  }
}
