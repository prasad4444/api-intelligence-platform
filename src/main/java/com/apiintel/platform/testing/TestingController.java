package com.apiintel.platform.testing;
import com.apiintel.platform.security.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/platform/testing")
public class TestingController {
  private final RepositoryAnalyzer analyzer; private final TestStudios studios; private final PermissionGuard guard;
  public TestingController(RepositoryAnalyzer a, TestStudios s, PermissionGuard g){ analyzer=a; studios=s; guard=g; }
  public record RepoBody(List<String> paths, Map<String,String> contents) {}
  @PostMapping("/repository/analyze")
  public RepositoryAnalyzer.Profile analyze(@RequestBody RepoBody body, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.TEST_GENERATE);
    return analyzer.analyze(body.paths(), body.contents());
  }
  public record JunitBody(String source) {}
  @PostMapping("/junit/plan")
  public Map<String,Object> junitPlan(@RequestBody JunitBody body, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.TEST_GENERATE);
    var ci = studios.parseJavaClass(body.source());
    var plan = studios.junitPlan(ci);
    return Map.of("class", ci, "plan", plan, "skeleton", studios.junitSkeleton(ci, plan),
        "status", "PROPOSAL_NOT_EXECUTED");
  }
  public record BddBody(String feature, List<TestStudios.Endpoint> endpoints, List<String> existingSteps) {}
  @PostMapping("/bdd/generate")
  public Map<String,Object> bdd(@RequestBody BddBody body, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.TEST_GENERATE);
    return Map.of("feature", studios.gherkin(body.feature(), body.endpoints()),
        "duplicateSteps", studios.duplicateSteps(body.existingSteps()==null?List.of():body.existingSteps()),
        "status", "PROPOSAL_NOT_EXECUTED");
  }
  @PostMapping("/coverage/jacoco")
  public TestStudios.Coverage coverage(@RequestBody String xml, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.TEST_GENERATE);
    return studios.parseJacoco(xml);
  }
}
