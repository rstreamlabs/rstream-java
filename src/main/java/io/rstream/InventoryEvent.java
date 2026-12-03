package io.rstream;

import java.time.Instant;
import java.util.List;

/** A projected inventory event in delivery order within its Engine connection. */
public sealed interface InventoryEvent {
  Metadata metadata();

  record Metadata(
      String id,
      Instant createdAt,
      String userId,
      String workspaceId,
      String projectId,
      String clusterId) {}

  enum Change {
    CREATED,
    UPDATED,
    DELETED
  }

  record Initial(
      Metadata metadata, Instant snapshotAt, List<ListedClient> clients, List<ListedTunnel> tunnels)
      implements InventoryEvent {
    public Initial {
      clients = List.copyOf(clients);
      tunnels = List.copyOf(tunnels);
    }
  }

  record ClientChanged(Metadata metadata, Change change, ListedClient client)
      implements InventoryEvent {}

  record TunnelChanged(Metadata metadata, Change change, ListedTunnel tunnel)
      implements InventoryEvent {}
}
