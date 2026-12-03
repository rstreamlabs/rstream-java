package io.rstream;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Engine filters for visible clients. A null label value matches any value of that label. */
public record ClientFilter(
    String id,
    InventoryStatus status,
    String userId,
    String agent,
    String channel,
    String version,
    String os,
    String arch,
    String protocolVersion,
    Map<String, String> labels) {
  public ClientFilter {
    labels = labels == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(labels));
  }

  public static Builder builder() {
    return new Builder();
  }

  public static ClientFilter all() {
    return builder().build();
  }

  public static ClientFilter online() {
    return builder().status(InventoryStatus.ONLINE).build();
  }

  public static final class Builder {
    private String id;
    private InventoryStatus status;
    private String userId;
    private String agent;
    private String channel;
    private String version;
    private String os;
    private String arch;
    private String protocolVersion;
    private Map<String, String> labels;

    public Builder id(String id) {
      this.id = id;
      return this;
    }

    public Builder status(InventoryStatus status) {
      this.status = status;
      return this;
    }

    public Builder userId(String userId) {
      this.userId = userId;
      return this;
    }

    public Builder agent(String agent) {
      this.agent = agent;
      return this;
    }

    public Builder channel(String channel) {
      this.channel = channel;
      return this;
    }

    public Builder version(String version) {
      this.version = version;
      return this;
    }

    public Builder os(String os) {
      this.os = os;
      return this;
    }

    public Builder arch(String arch) {
      this.arch = arch;
      return this;
    }

    public Builder protocolVersion(String protocolVersion) {
      this.protocolVersion = protocolVersion;
      return this;
    }

    public Builder labels(Map<String, String> labels) {
      this.labels = labels;
      return this;
    }

    public ClientFilter build() {
      return new ClientFilter(
          id, status, userId, agent, channel, version, os, arch, protocolVersion, labels);
    }
  }
}
