package io.rstream;

import com.fasterxml.jackson.annotation.JsonValue;

/** Connection status reported by the Engine. */
public enum InventoryStatus {
  ONLINE("online"),
  OFFLINE("offline");
  private final String wire;

  InventoryStatus(String wire) {
    this.wire = wire;
  }

  @JsonValue
  public String wireValue() {
    return wire;
  }
}
