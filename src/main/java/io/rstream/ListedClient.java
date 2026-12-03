package io.rstream;

import java.util.Map;

/** An Engine client as visible to the caller. Projected-out fields are null. */
public record ListedClient(
    String id,
    InventoryStatus status,
    String userId,
    String workspaceId,
    String projectId,
    String clusterId,
    String plan,
    String provider,
    String region,
    String endpoint,
    String agent,
    String channel,
    String version,
    String os,
    String arch,
    String protocolVersion,
    Map<String, String> labels) {
  public ListedClient {
    labels = labels == null ? null : Map.copyOf(labels);
  }
}
