package io.rstream.examples;

import io.rstream.InventoryFilter;
import io.rstream.RstreamClient;
import io.rstream.TunnelFilter;

public final class WatchTunnels {
  public static void main(String[] args) {
    try (var client = RstreamClient.fromEnv();
        var watch = client.inventory().watch(InventoryFilter.tunnels(TunnelFilter.online()), snapshot -> {
          System.out.printf("%s: %d online tunnels%n",
              snapshot.stale() ? "Last known inventory" : "Current inventory", snapshot.tunnels().size());
          snapshot.tunnels().forEach(tunnel -> System.out.printf("  %s %s%n", tunnel.id(), tunnel.name()));
        })) {
      watch.done().join();
    }
  }
}
