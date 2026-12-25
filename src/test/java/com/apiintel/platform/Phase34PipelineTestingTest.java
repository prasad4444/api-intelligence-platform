package com.apiintel.platform;
import com.apiintel.platform.pipeline.*;
import com.apiintel.platform.testing.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Phase34PipelineTestingTest {
  @Test void dagLevelsAndCycleDetection(){
    PipelineEngine e = new PipelineEngine();
    var def = new PipelineEngine.Definition("p1","t", List.of(
        new PipelineEngine.Node("a", PipelineEngine.NodeType.QUALITY_GATE, List.of(), Map.of("threshold","0.8"), 0, null),
        new PipelineEngine.Node("b", PipelineEngine.NodeType.APPROVAL, List.of("a"), Map.of(), 0, null)));
    assertTrue(e.validate(def).isEmpty());
    assertEquals(2, e.levels(def).size());
    var cyclic = new PipelineEngine.Definition("p2","t", List.of(
        new PipelineEngine.Node("a", PipelineEngine.NodeType.WEBHOOK, List.of("b"), Map.of(), 0, null),
        new PipelineEngine.Node("b", PipelineEngine.NodeType.WEBHOOK, List.of("a"), Map.of(), 0, null)));
    assertTrue(e.validate(cyclic).toString().contains("cycle"));
  }
  @Test void approvalGateBlocksAndQualityGateRuns(){
    PipelineEngine e = new PipelineEngine();
    new BuiltinPipelineHandlers(e, (m,u,h,b) -> new com.apiintel.platform.connectors.HttpJsonClient.Response(200,"{}"));
    var def = new PipelineEngine.Definition("p1","t", List.of(
        new PipelineEngine.Node("gate", PipelineEngine.NodeType.QUALITY_GATE, List.of(), Map.of("threshold","0.8"), 0, null),
        new PipelineEngine.Node("approve", PipelineEngine.NodeType.APPROVAL, List.of("gate"), Map.of(), 0, null)));
    var blocked = e.run(def, Map.of("coverage","0.9"), Set.of());
    assertEquals(PipelineEngine.Status.AWAITING_APPROVAL, blocked.status());
    var ok = e.run(def, Map.of("coverage","0.9"), Set.of("approve"));
    assertEquals(PipelineEngine.Status.SUCCEEDED, ok.status());
    var low = e.run(def, Map.of("coverage","0.5"), Set.of("approve"));
    assertEquals(PipelineEngine.Status.FAILED, low.status());
  }
  @Test void unknownHandlerFailsHonestly(){
    PipelineEngine e = new PipelineEngine();
    var def = new PipelineEngine.Definition("p","t", List.of(
        new PipelineEngine.Node("d", PipelineEngine.NodeType.DEVIN, List.of(), Map.of(), 0, null)));
    assertEquals(PipelineEngine.Status.FAILED, e.run(def, Map.of(), Set.of()).status());
  }
  @Test void repositoryAnalysisDetectsConventions(){
    var profile = new RepositoryAnalyzer().analyze(
        List.of("pom.xml","src/test/java/FooTest.java","src/test/resources/features/a.feature",".github/workflows/verify.yml"),
        Map.of("pom.xml","<java.version>17</java.version> junit-jupiter mockito jacoco cucumber"));
    assertEquals("maven", profile.buildTool()); assertEquals("5", profile.junitVersion());
    assertTrue(profile.cucumber()); assertEquals(1, profile.featureFiles().size());
  }
  @Test void junitPlanAndBddGeneration(){
    TestStudios s = new TestStudios();
    var ci = s.parseJavaClass("package com.x;\npublic class OrderService {\n private PaymentClient paymentClient;\n"
        + " public String place(String id, int qty) { return id; }\n}");
    assertEquals("OrderService", ci.className());
    var plan = s.junitPlan(ci);
    assertTrue(plan.stream().anyMatch(p -> p.kind().equals("boundary")));
    assertTrue(s.junitSkeleton(ci, plan).contains("@Mock PaymentClient"));
    String feature = s.gherkin("Orders", List.of(new TestStudios.Endpoint("GET","/orders",200,true)));
    assertTrue(feature.contains("401"));
    assertEquals(1, s.duplicateSteps(List.of("Given the API is available","Given the API is available")).size());
  }
  @Test void jacocoAndFailureClassification(){
    TestStudios s = new TestStudios();
    var cov = s.parseJacoco("<report><counter type=\"LINE\" missed=\"20\" covered=\"80\"/></report>");
    assertEquals(0.8, cov.line(), 0.001);
    assertEquals("AUTHENTICATION_FAILURE", s.classifyFailure("HTTP 401 Unauthorized"));
  }
}
