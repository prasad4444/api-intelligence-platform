package com.apiintel.platform.testing;
import java.util.*;
import java.util.regex.*;
import org.springframework.stereotype.Component;
/**
 * JUnit/BDD studio core (sections 27-35): test-plan generation from real method signatures,
 * Gherkin generation from endpoints, step-reuse/duplicate detection, JaCoCo coverage parsing,
 * failure classification. Generated code is a reviewable proposal — compile/execute/commit happen
 * only through pipeline gates with user approval; unexecuted tests are never marked passed.
 */
@Component
public class TestStudios {
  public record MethodInfo(String name, String returnType, List<String> parameters, boolean isPublic) {}
  public record ClassInfo(String packageName, String className, List<MethodInfo> methods, List<String> dependencies) {}
  public record Scenario(String name, String kind, String rationale) {}

  public ClassInfo parseJavaClass(String source){
    String pkg = match(source, "package\\s+([\\w.]+);", "");
    String cls = match(source, "(?:class|interface|record)\\s+(\\w+)", "Unknown");
    List<MethodInfo> methods = new ArrayList<>();
    Matcher m = Pattern.compile("(public|protected|private)?\\s+(?:static\\s+)?([\\w<>\\[\\], ?]+?)\\s+(\\w+)\\s*\\(([^)]*)\\)\\s*(?:throws [\\w, ]+)?\\{").matcher(source);
    while (m.find()) {
      if (m.group(3).equals(cls)) continue;
      List<String> params = m.group(4).isBlank() ? List.of()
          : Arrays.stream(m.group(4).split(",")).map(String::trim).toList();
      methods.add(new MethodInfo(m.group(3), m.group(2).trim(), params, "public".equals(m.group(1))));
    }
    List<String> deps = new ArrayList<>();
    Matcher f = Pattern.compile("private\\s+(?:final\\s+)?([A-Z]\\w+)\\s+\\w+;").matcher(source);
    while (f.find()) deps.add(f.group(1));
    return new ClassInfo(pkg, cls, methods, deps.stream().distinct().toList());
  }
  /** Meaningful scenario plan per public method — positive/negative/boundary/null where applicable. */
  public List<Scenario> junitPlan(ClassInfo ci){
    List<Scenario> out = new ArrayList<>();
    for (MethodInfo mi : ci.methods()) if (mi.isPublic()) {
      out.add(new Scenario(mi.name()+"_positive", "positive", "valid inputs produce expected "+mi.returnType()));
      for (String param : mi.parameters()) {
        String type = param.split("\\s+")[0];
        if (!isPrimitive(type)) out.add(new Scenario(mi.name()+"_null_"+lastWord(param), "negative", "null "+param+" handled per contract"));
        if (type.equals("String") || type.contains("List") || type.contains("Collection"))
          out.add(new Scenario(mi.name()+"_empty_"+lastWord(param), "boundary", "empty "+param));
        if (isNumeric(type)) {
          out.add(new Scenario(mi.name()+"_zero_"+lastWord(param), "boundary", "zero "+param));
          out.add(new Scenario(mi.name()+"_negative_"+lastWord(param), "boundary", "negative "+param));
        }
      }
      if (!ci.dependencies().isEmpty())
        out.add(new Scenario(mi.name()+"_dependencyFailure", "negative",
            "mocked dependency ("+String.join(", ", ci.dependencies())+") failure propagates/wraps per contract"));
    }
    return out;
  }
  /** Compile-ready JUnit 5 skeleton with Mockito mocks for dependencies. Assertions are explicit
   * placeholders for reviewer completion — labeled, never presented as finished tests. */
  public String junitSkeleton(ClassInfo ci, List<Scenario> plan){
    StringBuilder s = new StringBuilder();
    if (!ci.packageName().isBlank()) s.append("package ").append(ci.packageName()).append(";\n\n");
    s.append("import org.junit.jupiter.api.*;\nimport org.junit.jupiter.api.extension.ExtendWith;\n")
     .append("import org.mockito.*;\nimport org.mockito.junit.jupiter.MockitoExtension;\n")
     .append("import static org.junit.jupiter.api.Assertions.*;\n\n")
     .append("/** Generated proposal — complete assertions from the real contract, compile and run before commit. */\n")
     .append("@ExtendWith(MockitoExtension.class)\nclass ").append(ci.className()).append("Test {\n");
    for (String dep : ci.dependencies())
      s.append("  @Mock ").append(dep).append(" ").append(decap(dep)).append(";\n");
    s.append("  @InjectMocks ").append(ci.className()).append(" subject;\n");
    for (Scenario sc : plan)
      s.append("\n  @Test void ").append(sc.name()).append("() {\n")
       .append("    // ").append(sc.kind()).append(": ").append(sc.rationale()).append("\n")
       .append("    fail(\"complete assertion from contract: ").append(sc.name()).append("\");\n  }\n");
    return s.append("}\n").toString();
  }
  public record Endpoint(String method, String path, int successStatus, boolean authenticated) {}
  public String gherkin(String feature, List<Endpoint> endpoints){
    StringBuilder s = new StringBuilder("Feature: ").append(feature).append("\n");
    for (Endpoint e : endpoints) {
      s.append("\n  Scenario: ").append(e.method()).append(" ").append(e.path()).append(" succeeds\n")
       .append("    Given the API is available\n");
      if (e.authenticated()) s.append("    And I am authenticated with a valid token\n");
      s.append("    When I send a ").append(e.method()).append(" request to \"").append(e.path()).append("\"\n")
       .append("    Then the response status should be ").append(e.successStatus()).append("\n");
      if (e.authenticated())
        s.append("\n  Scenario: ").append(e.method()).append(" ").append(e.path()).append(" rejects unauthenticated\n")
         .append("    Given the API is available\n")
         .append("    When I send a ").append(e.method()).append(" request to \"").append(e.path()).append("\" without a token\n")
         .append("    Then the response status should be 401\n");
    }
    return s.toString();
  }
  /** Normalize step text (strip keyword/params) to detect reusable vs duplicate/ambiguous steps. */
  public static String normalizeStep(String step){
    return step.replaceFirst("^\\s*(Given|When|Then|And|But)\\s+","")
        .replaceAll("\"[^\"]*\"","{string}").replaceAll("\\b\\d+\\b","{int}")
        .trim().toLowerCase(Locale.ROOT);
  }
  public Map<String,List<String>> duplicateSteps(List<String> steps){
    Map<String,List<String>> byNorm = new LinkedHashMap<>();
    steps.forEach(st -> byNorm.computeIfAbsent(normalizeStep(st), k -> new ArrayList<>()).add(st));
    byNorm.values().removeIf(v -> v.size() < 2);
    return byNorm;
  }
  public record Coverage(double line, double branch, double method) {}
  public Coverage parseJacoco(String xml){
    return new Coverage(counter(xml,"LINE"), counter(xml,"BRANCH"), counter(xml,"METHOD"));
  }
  private static double counter(String xml, String type){
    Matcher m = Pattern.compile("<counter type=\""+type+"\" missed=\"(\\d+)\" covered=\"(\\d+)\"/>").matcher(xml);
    double missed=0, covered=0; boolean found=false;
    while (m.find()){ found=true; missed+=Double.parseDouble(m.group(1)); covered+=Double.parseDouble(m.group(2)); }
    return !found || (missed+covered)==0 ? 0.0 : covered/(missed+covered);
  }
  public String classifyFailure(String log){
    String l = log==null?"":log.toLowerCase(Locale.ROOT);
    if (l.contains("401") || l.contains("403") || l.contains("unauthorized")) return "AUTHENTICATION_FAILURE";
    if (l.contains("connection refused") || l.contains("timeout") || l.contains("unknownhost")) return "ENVIRONMENT_FAILURE";
    if (l.contains("no such") && l.contains("data")) return "TEST_DATA_FAILURE";
    if (l.contains("assertionerror") || l.contains("expected")) return "APPLICATION_OR_EXPECTATION_DEFECT_REVIEW";
    if (l.contains("compilation") || l.contains("cannot find symbol")) return "GENERATED_TEST_DEFECT";
    return "UNCLASSIFIED_REVIEW";
  }
  private static boolean isPrimitive(String t){ return Set.of("int","long","double","float","boolean","char","byte","short").contains(t); }
  private static boolean isNumeric(String t){ return Set.of("int","long","double","float","Integer","Long","Double","BigDecimal").contains(t); }
  private static String lastWord(String s){ String[] p=s.trim().split("\\s+"); return p[p.length-1]; }
  private static String decap(String s){ return Character.toLowerCase(s.charAt(0))+s.substring(1); }
  private static String match(String text, String regex, String fallback){
    Matcher m = Pattern.compile(regex).matcher(text==null?"":text);
    return m.find() ? m.group(1) : fallback;
  }
}
