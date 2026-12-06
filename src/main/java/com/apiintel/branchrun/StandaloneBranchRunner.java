package com.apiintel.branchrun;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Entry mode for isolated runner pods: executes exactly one claimed run and then
 * terminates the process. Runner pods share no application container, Kubernetes
 * credentials beyond their own namespace-limited service account, Docker socket,
 * or host filesystem.
 */
@Component
@ConditionalOnProperty(name = "BRANCH_RUNNER_MODE", havingValue = "standalone")
public class StandaloneBranchRunner implements ApplicationRunner {
  private final BranchRunExecutor executor;
  private final String runId;

  public StandaloneBranchRunner(BranchRunExecutor executor,
      @Value("${BRANCH_RUN_ID:}") String runId) {
    this.executor = executor;
    this.runId = runId;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (runId.isBlank()) {
      throw new IllegalStateException("BRANCH_RUN_ID is required in standalone runner mode");
    }
    executor.execute(runId);
    // The job completes when the process exits; Spring shutdown hooks clean up.
    System.exit(0);
  }
}
