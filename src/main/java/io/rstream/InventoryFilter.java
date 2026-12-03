package io.rstream;

import java.util.Objects;

/** Selects the resources and Engine-side filters for one subscription. */
public record InventoryFilter(ClientFilter clients, TunnelFilter tunnels) {
  public InventoryFilter {
    if (clients == null && tunnels == null)
      throw new IllegalArgumentException("Select clients, tunnels or both.");
  }

  public static InventoryFilter all() {
    return new InventoryFilter(ClientFilter.all(), TunnelFilter.all());
  }

  public static InventoryFilter clients(ClientFilter filter) {
    return new InventoryFilter(Objects.requireNonNull(filter), null);
  }

  public static InventoryFilter tunnels(TunnelFilter filter) {
    return new InventoryFilter(null, Objects.requireNonNull(filter));
  }
}
