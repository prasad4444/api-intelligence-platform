package com.apiintel.repository;

import java.nio.file.Path;
import java.security.Principal;

/** Authorization-aware repository source operations. Implementations must reauthorize every operation. */
public interface RepositoryAccessService {
  ResolvedRevision resolveLocalCheckout(String rootId, String ref, Principal principal);
  void authorizeLocalPath(String rootId, Path candidate, Principal principal);
}
