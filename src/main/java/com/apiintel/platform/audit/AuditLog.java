package com.apiintel.platform.audit;
import java.time.Instant; import java.util.*; import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.stereotype.Component;
/** Bounded in-memory audit ring (durable table in V8 migration; writer wiring is incremental).
 * Never record secrets — callers pass action/resource/outcome only. */
@Component
public class AuditLog {
  public record Entry(Instant at, String actor, String action, String resource, String outcome) {}
  private final Deque<Entry> entries = new ConcurrentLinkedDeque<>();
  public void record(String actor, String action, String resource, String outcome){
    entries.addFirst(new Entry(Instant.now(), actor==null?"anonymous":actor, action, resource, outcome));
    while (entries.size() > 1000) entries.pollLast();
  }
  public List<Entry> recent(int limit){ return entries.stream().limit(Math.max(0,Math.min(limit,1000))).toList(); }
}
