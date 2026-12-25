package com.apiintel.platform.testing;
import java.util.*;
import org.springframework.stereotype.Component;
/** Repository discovery from a file listing + key file contents (sections 26/30).
 * Analyze first: detects build/test/BDD conventions; never assumes a template. */
@Component
public class RepositoryAnalyzer {
  public record Profile(String buildTool, boolean multiModule, String javaVersion, String springBootVersion,
      String junitVersion, boolean mockito, boolean assertj, boolean cucumber, boolean jacoco,
      boolean restAssured, boolean wireMock, List<String> featureFiles, List<String> stepDefinitionFiles,
      List<String> testFiles, List<String> ciWorkflows, List<String> notes) {}
  public Profile analyze(List<String> paths, Map<String,String> contents){
    List<String> p = paths==null?List.of():paths;
    Map<String,String> c = contents==null?Map.of():contents;
    String all = String.join("\n", c.values());
    String build = p.stream().anyMatch(x -> x.endsWith("pom.xml")) ? "maven"
        : p.stream().anyMatch(x -> x.contains("build.gradle")) ? "gradle" : "unknown";
    boolean multi = p.stream().filter(x -> x.endsWith("pom.xml") || x.endsWith("build.gradle")).count() > 1;
    List<String> notes = new ArrayList<>();
    if ("unknown".equals(build)) notes.add("no pom.xml/build.gradle found — generation blocked until build tool identified");
    boolean cucumber = all.contains("cucumber") || p.stream().anyMatch(x -> x.endsWith(".feature"));
    if (!cucumber) notes.add("no Cucumber/BDD framework detected — do not create parallel framework without user decision");
    return new Profile(build, multi,
        extract(all, "<java.version>([^<]+)</java.version>", "sourceCompatibility\\s*=\\s*['\"]([^'\"]+)"),
        extract(all, "spring-boot-starter-parent</artifactId>\\s*<version>([^<]+)</version>", null),
        all.contains("junit-jupiter") || all.contains("org.junit.jupiter") ? "5"
          : all.contains("junit:junit") || all.contains("org.junit.Test") ? "4" : "unknown",
        all.contains("mockito"), all.contains("assertj"), cucumber,
        all.contains("jacoco"), all.contains("rest-assured") || all.contains("restassured"),
        all.contains("wiremock"),
        filter(p, ".feature"), p.stream().filter(x -> x.contains("steps") && x.endsWith(".java")).toList(),
        p.stream().filter(x -> x.contains("/test/") && (x.endsWith("Test.java") || x.endsWith("Tests.java"))).toList(),
        p.stream().filter(x -> x.contains(".github/workflows/") || x.endsWith("Jenkinsfile")).toList(),
        notes);
  }
  private static List<String> filter(List<String> p, String suffix){
    return p.stream().filter(x -> x.endsWith(suffix)).toList(); }
  private static String extract(String text, String... patterns){
    for (String pat : patterns) { if (pat==null) continue;
      var m = java.util.regex.Pattern.compile(pat).matcher(text);
      if (m.find()) return m.group(1); }
    return "unknown";
  }
}
