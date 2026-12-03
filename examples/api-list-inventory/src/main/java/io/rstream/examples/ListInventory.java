package io.rstream.examples;

import io.rstream.ClientFilter;
import io.rstream.RstreamClient;
import io.rstream.TunnelFilter;

public final class ListInventory {
  public static void main(String[] args) {
    var kind = args.length == 0 ? "both" : args[0];
    if (args.length > 1 || !java.util.Set.of("clients", "tunnels", "both").contains(kind)) {
      throw new IllegalArgumentException("Expected clients, tunnels or both.");
    }
    try (var client = RstreamClient.fromEnv()) {
      var inventory = client.inventory();
      if (!kind.equals("tunnels")) {
        for (var row : inventory.listClients(ClientFilter.online())) {
          System.out.printf("client %s %s%n", row.id(), row.agent());
        }
      }
      if (!kind.equals("clients")) {
        for (var row : inventory.listTunnels(TunnelFilter.online())) {
          System.out.printf("tunnel %s %s%n", row.id(), row.name());
        }
      }
    }
  }
}
