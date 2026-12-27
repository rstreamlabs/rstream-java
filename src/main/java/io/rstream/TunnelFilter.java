package io.rstream;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Engine filters for visible tunnels. A null label value matches any value of that label. */
public record TunnelFilter(
    String id,
    InventoryStatus status,
    String userId,
    String name,
    String type,
    String clientId,
    String protocol,
    String hostname,
    Boolean publish,
    String httpVersion,
    Map<String, String> labels,
    String guestAuth) {
  public TunnelFilter(
      String id,
      InventoryStatus status,
      String userId,
      String name,
      String type,
      String clientId,
      String protocol,
      String hostname,
      Boolean publish,
      String httpVersion,
      Map<String, String> labels) {
    this(
        id,
        status,
        userId,
        name,
        type,
        clientId,
        protocol,
        hostname,
        publish,
        httpVersion,
        labels,
        null);
  }

  public TunnelFilter {
    labels = labels == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(labels));
  }

  public static Builder builder() {
    return new Builder();
  }

  public static TunnelFilter all() {
    return builder().build();
  }

  public static TunnelFilter online() {
    return builder().status(InventoryStatus.ONLINE).build();
  }

  public static final class Builder {
    private String id;
    private InventoryStatus status;
    private String userId;
    private String name;
    private String type;
    private String clientId;
    private String protocol;
    private String hostname;
    private String guestAuth;

    public Builder guestAuth(String method) {
      guestAuth = method;
      return this;
    }

    private Boolean publish;
    private String httpVersion;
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

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder type(String type) {
      this.type = type;
      return this;
    }

    public Builder clientId(String clientId) {
      this.clientId = clientId;
      return this;
    }

    public Builder protocol(String protocol) {
      this.protocol = protocol;
      return this;
    }

    public Builder hostname(String hostname) {
      this.hostname = hostname;
      return this;
    }

    public Builder publish(Boolean publish) {
      this.publish = publish;
      return this;
    }

    public Builder httpVersion(String httpVersion) {
      this.httpVersion = httpVersion;
      return this;
    }

    public Builder labels(Map<String, String> labels) {
      this.labels = labels;
      return this;
    }

    public TunnelFilter build() {
      return new TunnelFilter(
          id,
          status,
          userId,
          name,
          type,
          clientId,
          protocol,
          hostname,
          publish,
          httpVersion,
          labels,
          guestAuth);
    }
  }
}
