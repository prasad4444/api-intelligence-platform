package com.apiintel.repository;

import java.time.Instant;

/** Immutable repository revision resolved before any read, export, or run. */
public record ResolvedRevision(
    RepositorySourceType sourceType,
    String sourceId,
    String repository,
    String requestedRef,
    String commitSha,
    Instant resolvedAt,
    String resolverUser) {
  public ResolvedRevision {
    if (sourceType == null) throw new IllegalArgumentException("Repository source type is required");
    if (sourceId == null || sourceId.isBlank()) throw new IllegalArgumentException("Repository source id is required");
    if (requestedRef == null || requestedRef.isBlank()) throw new IllegalArgumentException("Repository ref is required");
    if (commitSha == null || !commitSha.matches("[0-9a-f]{40}|[0-9a-f]{64}")) {
      throw new IllegalArgumentException("Repository ref did not resolve to a commit SHA");
    }
    if (resolvedAt == null) resolvedAt = Instant.now();
  }
}
