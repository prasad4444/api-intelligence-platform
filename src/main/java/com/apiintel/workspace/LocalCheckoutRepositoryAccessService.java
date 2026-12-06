package com.apiintel.workspace;

import com.apiintel.repository.RepositoryAccessService;
import com.apiintel.repository.RepositoryRootService;
import com.apiintel.repository.RepositorySourceType;
import com.apiintel.repository.ResolvedRevision;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Instant;
import org.springframework.stereotype.Service;

/** Local checkout implementation of the repository access boundary. Reads never checkout or mutate the worktree. */
@Service
public class LocalCheckoutRepositoryAccessService implements RepositoryAccessService {
  private final RepositoryRootService roots;
  private final LocalGitRepository git;

  public LocalCheckoutRepositoryAccessService(RepositoryRootService roots, LocalGitRepository git) {
    this.roots = roots;
    this.git = git;
  }

  @Override
  public ResolvedRevision resolveLocalCheckout(String rootId, String ref, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    String sha = git.resolve(root, ref);
    return new ResolvedRevision(RepositorySourceType.LOCAL_CHECKOUT, rootId,
        root.getFileName().toString(), ref, sha, Instant.now(), principal.getName());
  }

  @Override
  public void authorizeLocalPath(String rootId, Path candidate, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    try {
      Path canonical = candidate.toRealPath();
      if (!canonical.startsWith(root)) throw new IllegalArgumentException("Repository path escapes the authorized checkout");
    } catch (java.io.IOException failure) {
      throw new IllegalArgumentException("Repository path is unavailable");
    }
  }

  public LocalGitRepository.Browse browse(String rootId, String ref, String path, int maxBytes, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    return git.browse(root, ref, path, maxBytes);
  }

  public String read(String rootId, String ref, String path, int maxBytes, String expectedCommit, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    return git.read(root, ref, path, maxBytes, expectedCommit);
  }

  public java.util.List<LocalGitRepository.Branch> branches(String rootId, Principal principal) {
    return git.branches(roots.authorize(rootId, principal));
  }
}
