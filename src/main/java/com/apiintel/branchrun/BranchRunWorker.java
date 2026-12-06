package com.apiintel.branchrun;

import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Durable queue consumer for branch runs. Claims are atomic: the transition out of
 * QUEUED uses the record's optimistic revision, so exactly one worker wins even with
 * concurrent pollers. Leases bound how long a crashed worker can hold a run; the
 * reaper requeues expired claims with bounded retries.
 */
@Service
public class BranchRunWorker {
  private static final int MAX_RETRIES = 2;

  private final RecordStore store;
  private final BranchRunExecutor executor;
  private final String instanceId = UUID.randomUUID().toString();
  private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
  private final ExecutorService pool = Executors.newFixedThreadPool(2, task -> {
    var thread = new Thread(task, "branch-run-worker");
    thread.setDaemon(true);
    return thread;
  });

  public BranchRunWorker(RecordStore store, BranchRunExecutor executor) {
    this.store = store;
    this.executor = executor;
  }

  @Scheduled(fixedDelay = 2000, initialDelay = 3000)
  public void poll() {
    for (ObjectNode run : store.list(BranchRunService.KIND)) {
      String status = run.path("status").asText();
      if ("QUEUED".equals(status)) tryClaim(run);
      else if (BranchRunService.ACTIVE.contains(status)) reapIfExpired(run);
    }
  }

  private void tryClaim(ObjectNode queued) {
    String id = queued.path("id").asText();
    if (inFlight.contains(id)) return;
    int timeoutSeconds = queued.path("input").path("timeoutSeconds").asInt(900);
    queued.put("status", "CLAIMED");
    queued.put("leaseOwner", instanceId);
    // The lease covers the bounded execution timeout plus startup margin.
    queued.put("leaseExpiresAt", Instant.now().plusSeconds(timeoutSeconds + 120).toString());
    final ObjectNode claimed;
    try {
      claimed = store.save(BranchRunService.KIND, queued, "branch-run-worker");
    } catch (ResponseStatusException conflict) {
      return; // Another worker claimed it first.
    } catch (RuntimeException conflict) {
      return;
    }
    inFlight.add(id);
    pool.submit(() -> {
      try {
        executor.execute(id);
      } finally {
        inFlight.remove(id);
      }
    });
    claimed.path("id"); // keep claim referenced for clarity
  }

  /** A crashed worker leaves an active run with an expired lease; requeue or fail it. */
  private void reapIfExpired(ObjectNode run) {
    if (inFlight.contains(run.path("id").asText())) return;
    String leaseExpiry = run.path("leaseExpiresAt").asText();
    if (leaseExpiry.isBlank()) return;
    Instant expires;
    try {
      expires = Instant.parse(leaseExpiry);
    } catch (RuntimeException invalid) {
      return;
    }
    if (Instant.now().isBefore(expires)) return;
    int retries = run.path("retryCount").asInt();
    if (retries < MAX_RETRIES) {
      run.put("status", "QUEUED");
      run.put("retryCount", retries + 1);
      run.remove("leaseOwner");
      run.remove("leaseExpiresAt");
      BranchRunService.appendLog(run, "Worker lease expired; requeued (attempt " + (retries + 2) + ").");
    } else {
      run.put("status", "ERROR");
      run.put("failureType", "INFRASTRUCTURE_FAILURE");
      run.put("finishedAt", Instant.now().toString());
      BranchRunService.appendLog(run, "Worker lease expired repeatedly; the run could not be completed.");
    }
    try {
      store.save(BranchRunService.KIND, run, "branch-run-worker");
    } catch (RuntimeException conflict) {
      // Concurrent transition wins.
    }
  }
}
