package io.rstream;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

final class InventoryState {
  private final List<ListedClient> clients = new ArrayList<>();
  private final List<ListedTunnel> tunnels = new ArrayList<>();
  private boolean current;

  InventorySnapshot accept(InventoryEvent event) {
    if (event instanceof InventoryEvent.Initial initial) {
      clients.clear();
      clients.addAll(initial.clients());
      tunnels.clear();
      tunnels.addAll(initial.tunnels());
      current = true;
    } else {
      if (!current)
        throw EngineJson.invalid("Inventory changes arrived before the initial snapshot.");
      if (event instanceof InventoryEvent.ClientChanged change) {
        apply(clients, change.client(), ListedClient::id, change.change());
      } else if (event instanceof InventoryEvent.TunnelChanged change) {
        apply(tunnels, change.tunnel(), ListedTunnel::id, change.change());
      }
    }
    return new InventorySnapshot(clients, tunnels, false);
  }

  InventorySnapshot disconnected() {
    if (!current) return null;
    current = false;
    return new InventorySnapshot(clients, tunnels, true);
  }

  private static <T> void apply(
      List<T> rows, T row, Function<T, String> id, InventoryEvent.Change change) {
    var key = id.apply(row);
    if (key == null || key.isEmpty())
      throw EngineJson.invalid("An inventory change is missing its id.");
    for (int index = 0; index < rows.size(); index++) {
      if (!key.equals(id.apply(rows.get(index)))) continue;
      if (change == InventoryEvent.Change.DELETED) rows.remove(index);
      else rows.set(index, row);
      return;
    }
    if (change != InventoryEvent.Change.DELETED) rows.add(row);
  }
}
