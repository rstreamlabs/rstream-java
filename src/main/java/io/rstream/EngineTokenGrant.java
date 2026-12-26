package io.rstream;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Actions granted by a backend on one Engine project. */
public final class EngineTokenGrant {
  private static final Pattern REFERENCE = Pattern.compile("[a-zA-Z0-9_.-]{1,128}");
  private static final Set<String> CLIENT_FIELDS =
      Set.of(
          "id",
          "status",
          "user_id",
          "workspace_id",
          "project_id",
          "endpoint",
          "cluster_id",
          "plan",
          "provider",
          "region",
          "agent",
          "channel",
          "version",
          "os",
          "arch",
          "protocol_version",
          "labels");
  private static final Set<String> TUNNEL_FIELDS =
      Set.of(
          "client_id",
          "user_id",
          "workspace_id",
          "project_id",
          "cluster_id",
          "plan",
          "provider",
          "region",
          "status",
          "id",
          "creation_date",
          "name",
          "type",
          "publish",
          "protocol",
          "labels",
          "geo_ip",
          "trusted_ips",
          "host",
          "hostname",
          "port",
          "tls_mode",
          "tls_alpns",
          "tls_min_version",
          "tls_ciphers",
          "mtls_auth",
          "http_cors",
          "http_version",
          "http_use_tls",
          "upstream_tls",
          "datagram_guaranteed_delivery",
          "token_auth",
          "rstream_auth",
          "challenge_mode",
          "guest_auth");
  private final String projectId;
  private final Map<String, Object> scopes;
  private final List<String> permissions;

  private EngineTokenGrant(Builder builder) {
    projectId = reference(builder.projectId);
    var rights = new ArrayList<String>();
    if (builder.clients != null || builder.tunnels != null)
      rights.add("tunnels.resources.read-only");
    if (builder.create) rights.add("tunnels.tunnels.create-delete");
    if (builder.connect) rights.add("tunnels.streams.create-delete");
    if (rights.isEmpty()) throw new IllegalArgumentException("Select at least one Engine action.");
    permissions = List.copyOf(rights);
    var tunnels = new LinkedHashMap<String, Object>();
    tunnels.put("list", builder.tunnels == null ? false : builder.tunnels);
    if (builder.create) tunnels.put("create", builder.guestRule == null ? true : builder.guestRule);
    if (builder.connect) tunnels.put("connect", true);
    scopes =
        Map.of(
            "clients",
            Map.of("list", builder.clients == null ? false : builder.clients),
            "tunnels",
            Map.copyOf(tunnels));
  }

  static String reference(String value) {
    if (value == null || !REFERENCE.matcher(value).matches() || value.equals("-"))
      throw new IllegalArgumentException("Invalid credential or project reference.");
    return value;
  }

  static long seconds(Duration ttl) {
    if (ttl == null || ttl.getNano() != 0 || ttl.getSeconds() < 1 || ttl.getSeconds() > 3600)
      throw new IllegalArgumentException("Use a whole-second lifetime between 1 and 3600 seconds.");
    return ttl.getSeconds();
  }

  Map<String, Object> claims() {
    return Map.of(
        "permissions",
        permissions,
        "resources",
        Map.of("tunnels", Map.of("projects", List.of(projectId), "scopes", scopes)));
  }

  public static Builder forProject(String projectId) {
    return new Builder(projectId);
  }

  public static final class Builder {
    private final String projectId;
    private Object clients, tunnels;
    private boolean create, connect;
    private Map<String, Object> guestRule;

    public Builder createGuestTunnels(GuestAccess audience, boolean tokenAuth) {
      return restricted(audience.method(), audience.bounds(), tokenAuth);
    }

    public Builder createPasswordTunnels(boolean tokenAuth) {
      return restricted("password", Map.of("password", true), tokenAuth);
    }

    private Builder restricted(String method, Map<String, Object> bounds, boolean tokenAuth) {
      create = true;
      guestRule =
          Map.of(
              "guests", bounds, "filters", Map.of("guest_auth", method, "token_auth", tokenAuth));
      return this;
    }

    private Builder(String projectId) {
      this.projectId = projectId;
    }

    private static Object selection(Set<String> allowed, String[] fields) {
      if (fields.length == 0) return true;
      var selected = new LinkedHashMap<String, Boolean>();
      for (String field : fields) {
        if (field == null || !allowed.contains(field))
          throw new IllegalArgumentException("Unknown inventory field.");
        selected.put(field, true);
      }
      return Map.of("select", Map.copyOf(selected));
    }

    public Builder listClients(String... fields) {
      clients = selection(CLIENT_FIELDS, fields);
      return this;
    }

    public Builder listTunnels(String... fields) {
      tunnels = selection(TUNNEL_FIELDS, fields);
      return this;
    }

    public Builder createTunnels() {
      create = true;
      return this;
    }

    public Builder connectStreams() {
      connect = true;
      return this;
    }

    public EngineTokenGrant build() {
      return new EngineTokenGrant(this);
    }
  }
}
