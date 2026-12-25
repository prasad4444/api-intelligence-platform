package com.apiintel.platform.pipeline;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import org.springframework.stereotype.Component;
/**
 * DAG pipeline engine (section 14 core): topological execution, parallel-ready levels, conditional
 * skip, retries with cap, approval gates, cancellation, variable substitution, execution history.
 * Node handlers are registered by type; unknown types fail the node honestly (never fake success).
 * No arbitrary user code execution.
 */
@Component
public class PipelineEngine {
  public enum NodeType { API_REQUEST, OPENAPI_VALIDATE, TEST_GENERATE, TEST_EXECUTE, AI_ANALYZE,
    GITHUB, JIRA, DEVIN, SPLUNK_SEARCH, QUALITY_GATE, APPROVAL, WEBHOOK, NOTIFY, JUNIT_GENERATE,
    JUNIT_EXECUTE, COVERAGE, BDD_GENERATE, BDD_EXECUTE, GIT_COMMIT, GIT_PUSH }
  public record Node(String id, NodeType type, List<String> dependsOn, Map<String,String> config,
                     int retries, String condition) {
    public Node { dependsOn = dependsOn==null?List.of():List.copyOf(dependsOn);
      config = config==null?Map.of():Map.copyOf(config); retries = Math.max(0, Math.min(retries, 5)); }
  }
  public record Definition(String id, String name, List<Node> nodes) {
    public Definition { nodes = nodes==null?List.of():List.copyOf(nodes); }
  }
  public enum Status { SUCCEEDED, FAILED, SKIPPED, AWAITING_APPROVAL, CANCELLED }
  public record NodeResult(String nodeId, Status status, String detail, int attempts) {}
  public record Execution(String id, String pipelineId, Status status, List<NodeResult> results,
                          Map<String,String> variables) {}
  public interface Handler { String run(Node node, Map<String,String> vars) throws Exception; }
  private final Map<NodeType,Handler> handlers = new ConcurrentHashMap<>();
  private final Map<String,Execution> history = new ConcurrentHashMap<>();
  private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
  public void register(NodeType type, Handler h){ handlers.put(type, h); }
  public void cancel(String executionId){ cancelled.add(executionId); }
  public Optional<Execution> execution(String id){ return Optional.ofNullable(history.get(id)); }
  public List<Execution> history(){ return List.copyOf(history.values()); }

  public List<String> validate(Definition d){
    List<String> errors = new ArrayList<>();
    Set<String> ids = new HashSet<>();
    for (Node n : d.nodes()) {
      if (n.id()==null || n.id().isBlank()) errors.add("node id required");
      else if (!ids.add(n.id())) errors.add("duplicate node id: "+n.id());
      if (n.type()==null) errors.add("node type required: "+n.id());
    }
    for (Node n : d.nodes()) for (String dep : n.dependsOn())
      if (!ids.contains(dep)) errors.add("unknown dependency "+dep+" of "+n.id());
    if (errors.isEmpty()) { try { levels(d); } catch (IllegalStateException e){ errors.add(e.getMessage()); } }
    return errors;
  }
  /** Topological levels; nodes in same level may run in parallel. */
  public List<List<Node>> levels(Definition d){
    Map<String,Node> byId = new HashMap<>(); d.nodes().forEach(n -> byId.put(n.id(), n));
    Set<String> done = new HashSet<>(); List<List<Node>> out = new ArrayList<>();
    while (done.size() < d.nodes().size()) {
      List<Node> level = d.nodes().stream()
          .filter(n -> !done.contains(n.id()) && done.containsAll(n.dependsOn())).toList();
      if (level.isEmpty()) throw new IllegalStateException("pipeline has a dependency cycle");
      out.add(level); level.forEach(n -> done.add(n.id()));
    }
    return out;
  }
  static String substitute(String value, Map<String,String> vars){
    String v = value;
    for (var e : vars.entrySet()) v = v.replace("${"+e.getKey()+"}", e.getValue());
    return v;
  }
  static boolean conditionMet(String condition, Map<String,String> vars){
    if (condition==null || condition.isBlank()) return true;
    String[] p = condition.split("==",2);
    if (p.length==2) return substitute(p[0].trim(), vars).equals(p[1].trim());
    return Boolean.parseBoolean(substitute(condition.trim(), vars));
  }
  public Execution run(Definition d, Map<String,String> variables, Set<String> approvedNodeIds){
    List<String> errors = validate(d);
    String execId = UUID.randomUUID().toString();
    if (!errors.isEmpty()) {
      Execution e = new Execution(execId, d.id(), Status.FAILED,
          List.of(new NodeResult("-", Status.FAILED, String.join("; ", errors), 0)), Map.copyOf(variables));
      history.put(execId, e); return e;
    }
    Map<String,String> vars = new ConcurrentHashMap<>(variables==null?Map.of():variables);
    List<NodeResult> results = Collections.synchronizedList(new ArrayList<>());
    Set<String> failed = ConcurrentHashMap.newKeySet();
    Status overall = Status.SUCCEEDED;
    for (List<Node> level : levels(d)) {
      if (cancelled.contains(execId)) { overall = Status.CANCELLED; break; }
      for (Node n : level) {
        if (n.dependsOn().stream().anyMatch(failed::contains)) {
          results.add(new NodeResult(n.id(), Status.SKIPPED, "dependency failed", 0)); failed.add(n.id()); continue;
        }
        if (!conditionMet(n.condition(), vars)) {
          results.add(new NodeResult(n.id(), Status.SKIPPED, "condition not met", 0)); continue;
        }
        if (n.type()==NodeType.APPROVAL && (approvedNodeIds==null || !approvedNodeIds.contains(n.id()))) {
          results.add(new NodeResult(n.id(), Status.AWAITING_APPROVAL, "approval required", 0));
          failed.add(n.id()); overall = Status.AWAITING_APPROVAL; continue;
        }
        Handler h = handlers.get(n.type());
        if (h==null) {
          results.add(new NodeResult(n.id(), Status.FAILED, "no handler registered for "+n.type(), 0));
          failed.add(n.id()); overall = Status.FAILED; continue;
        }
        int attempts = 0; String detail = null; boolean ok = false;
        while (attempts <= n.retries() && !ok) {
          attempts++;
          try { detail = h.run(n, vars); ok = true; }
          catch (Exception e){ detail = e.getMessage(); }
        }
        results.add(new NodeResult(n.id(), ok?Status.SUCCEEDED:Status.FAILED, detail, attempts));
        if (!ok) { failed.add(n.id()); if (overall==Status.SUCCEEDED) overall = Status.FAILED; }
      }
    }
    Execution e = new Execution(execId, d.id(), overall, List.copyOf(results), Map.copyOf(vars));
    history.put(execId, e); return e;
  }
}
