package io.rstream;

import java.util.List;

/** A complete visible inventory. While disconnected the last known rows are marked stale. */
public record InventorySnapshot(
    List<ListedClient> clients, List<ListedTunnel> tunnels, boolean stale) {
  public InventorySnapshot {
    clients = List.copyOf(clients);
    tunnels = List.copyOf(tunnels);
  }
}
