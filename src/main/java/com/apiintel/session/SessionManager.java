package com.apiintel.session;

import com.apiintel.schedule.ScheduleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Session-expiry intelligence (§14, scenario C; §47 human states).
 *
 * <p>When a session or credential expires mid-flight, the platform pauses
 * the dependent work instead of failing it:
 * <ol>
 *   <li>{@code SchedulerEngine} finishes the run as {@code WAITING_FOR_LOGIN}
 *       (never DEAD) and notifies the owner once.</li>
 *   <li>The owner re-authenticates legitimately — reconnect in Connection
 *       Studio, a fresh token, an interactive browser sign-in. Nothing here
 *       re-authenticates on the owner's behalf.</li>
 *   <li>The owner resumes the paused run here. Resume revalidates first:
 *       the run must still be {@code WAITING_FOR_LOGIN}, its schedule must
 *       be {@code ACTIVE} and owned by the caller.</li>
 *   <li>The run is re-queued, never executed inline. Execution-time
 *       revalidation in {@code SchedulerEngine.execute()} (owner + connection
 *       state, via {@code ReportService.run}) is the safety net: a run
 *       resumed against a still-broken connection pauses again instead of
 *       running against dead credentials or duplicating an external action.
 *   </ol>
 *
 * <p>{@code WAITING_FOR_LOGIN} is the first §47 human state to exist in
 * the codebase. The rest of the vocabulary ({@code WAITING_FOR_APPROVAL},
 * {@code WAITING_FOR_USER_ACTION}, {@code WAITING_FOR_NETWORK},
 * {@code PAUSED}) arrives with the workflow/human-assisted work in
 * Phase 2/8 — this service is the seam they plug into.
 */
@Service
public class SessionManager {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final ScheduleService schedules;

  public SessionManager(ScheduleService schedules) {
    this.schedules = schedules;
  }

  /** Runs paused for expired credentials, owned by the caller. */
  public List<ObjectNode> waitingRuns(String username) {
    return schedules.waitingRuns(username);
  }

  /**
   * Resumes one paused run after re-authentication. Revalidates before
   * re-queueing: the run must still be {@code WAITING_FOR_LOGIN} and its
   * schedule must be {@code ACTIVE} and owned by the caller (the
   * {@code schedules.get} call enforces ownership and throws otherwise).
   * A paused schedule stays paused — resume the schedule first.
   */
  public ObjectNode resumeRun(String runId, String username) {
    ObjectNode run = schedules.runById(runId);
    if (run == null) {
      throw new ResponseStatusException(
        org.springframework.http.HttpStatus.NOT_FOUND, "Run not found");
    }
    var schedule = schedules.get(run.path("scheduleId").asText(), username);
    if (!"WAITING_FOR_LOGIN".equals(run.path("status").asText())) {
      throw new IllegalArgumentException(
        "Run is not waiting for login (status: " + run.path("status").asText() + ")");
    }
    if (!"ACTIVE".equals(schedule.path("status").asText())) {
      throw new IllegalArgumentException(
        "Schedule is not ACTIVE; resume the schedule first");
    }
    return schedules.resumeWaitingRun(runId, username);
  }

  /**
   * Resumes every waiting run the caller owns whose schedule is still
   * ACTIVE. Runs on paused/deleted schedules are left waiting and listed
   * in the result, so the caller can see exactly what still needs them.
   */
  public ObjectNode resumeAllWaiting(String username) {
    var out = MAPPER.createObjectNode();
    var resumed = out.putArray("resumed");
    var skipped = out.putArray("skipped");
    for (ObjectNode run : schedules.waitingRuns(username)) {
      String runId = run.path("id").asText();
      try {
        resumeRun(runId, username);
        resumed.add(runId);
      } catch (RuntimeException e) {
        var entry = skipped.addObject();
        entry.put("runId", runId);
        entry.put("scheduleId", run.path("scheduleId").asText());
        entry.put("reason", e.getMessage() == null
          ? e.getClass().getSimpleName() : e.getMessage());
      }
    }
    out.put("resumedCount", resumed.size());
    out.put("skippedCount", skipped.size());
    return out;
  }

  /** Convenience for controllers: the waiting list as a JSON array node. */
  public JsonNode waitingRunsNode(String username) {
    var array = MAPPER.createArrayNode();
    waitingRuns(username).forEach(array::add);
    return array;
  }
}
