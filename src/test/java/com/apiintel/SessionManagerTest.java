package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.schedule.ScheduleService;
import com.apiintel.session.SessionManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/**
 * SessionManager revalidation rules (mocked ScheduleService): resume only
 * re-queues a run that is still WAITING_FOR_LOGIN on an ACTIVE schedule
 * owned by the caller. The happy-path re-queue against a real database
 * lives in SessionExpiryTest.
 */
class SessionManagerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private ObjectNode run(String id, String scheduleId, String status) {
    return JSON.createObjectNode()
      .put("id", id).put("scheduleId", scheduleId).put("status", status)
      .put("ownerId", "alice-id").put("plannedAt", "2026-12-02T00:00:00Z");
  }

  private ObjectNode schedule(String id, String status) {
    return JSON.createObjectNode()
      .put("id", id).put("ownerId", "alice-id").put("status", status);
  }

  @Test
  void resumeRunDelegatesWhenWaitingAndActive() {
    var schedules = mock(ScheduleService.class);
    when(schedules.runById("run-1")).thenReturn(run("run-1", "sched-1", "WAITING_FOR_LOGIN"));
    when(schedules.get("sched-1", "alice")).thenReturn(schedule("sched-1", "ACTIVE"));
    when(schedules.resumeWaitingRun("run-1", "alice"))
      .thenReturn(run("run-1", "sched-1", "QUEUED"));

    var resumed = new SessionManager(schedules).resumeRun("run-1", "alice");

    assertEquals("QUEUED", resumed.path("status").asText());
    verify(schedules).resumeWaitingRun("run-1", "alice");
  }

  @Test
  void resumeRunRefusesNonWaitingRun() {
    var schedules = mock(ScheduleService.class);
    when(schedules.runById("run-1")).thenReturn(run("run-1", "sched-1", "QUEUED"));
    when(schedules.get("sched-1", "alice")).thenReturn(schedule("sched-1", "ACTIVE"));

    assertThrows(IllegalArgumentException.class,
      () -> new SessionManager(schedules).resumeRun("run-1", "alice"));
    verify(schedules, never()).resumeWaitingRun(anyString(), anyString());
  }

  @Test
  void resumeRunRefusesPausedSchedule() {
    var schedules = mock(ScheduleService.class);
    when(schedules.runById("run-1")).thenReturn(run("run-1", "sched-1", "WAITING_FOR_LOGIN"));
    when(schedules.get("sched-1", "alice")).thenReturn(schedule("sched-1", "PAUSED"));

    assertThrows(IllegalArgumentException.class,
      () -> new SessionManager(schedules).resumeRun("run-1", "alice"));
    verify(schedules, never()).resumeWaitingRun(anyString(), anyString());
  }

  @Test
  void resumeRunThrowsNotFoundForUnknownRun() {
    var schedules = mock(ScheduleService.class);
    when(schedules.runById("nope")).thenReturn(null);

    assertThrows(ResponseStatusException.class,
      () -> new SessionManager(schedules).resumeRun("nope", "alice"));
  }

  @Test
  void resumeAllWaitingResumesActiveAndSkipsPaused() {
    var schedules = mock(ScheduleService.class);
    var manager = new SessionManager(schedules);
    when(schedules.waitingRuns("alice")).thenReturn(java.util.List.of(
      run("run-1", "sched-1", "WAITING_FOR_LOGIN"),
      run("run-2", "sched-2", "WAITING_FOR_LOGIN")));
    when(schedules.runById("run-1")).thenReturn(run("run-1", "sched-1", "WAITING_FOR_LOGIN"));
    when(schedules.runById("run-2")).thenReturn(run("run-2", "sched-2", "WAITING_FOR_LOGIN"));
    when(schedules.get("sched-1", "alice")).thenReturn(schedule("sched-1", "ACTIVE"));
    when(schedules.get("sched-2", "alice")).thenReturn(schedule("sched-2", "PAUSED"));
    when(schedules.resumeWaitingRun("run-1", "alice"))
      .thenReturn(run("run-1", "sched-1", "QUEUED"));

    var result = manager.resumeAllWaiting("alice");

    assertEquals(1, result.path("resumedCount").asInt());
    assertEquals(1, result.path("skippedCount").asInt());
    assertEquals("run-1", result.path("resumed").get(0).asText());
    assertEquals("run-2", result.path("skipped").get(0).path("runId").asText());
    assertTrue(result.path("skipped").get(0).path("reason").asText().contains("ACTIVE"));
    verify(schedules).resumeWaitingRun("run-1", "alice");
    verify(schedules, never()).resumeWaitingRun(eq("run-2"), anyString());
  }
}
