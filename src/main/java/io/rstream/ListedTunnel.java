package io.rstream;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** An Engine tunnel as visible to the caller. Projected-out fields are null. */
public record ListedTunnel(
    String id,
    InventoryStatus status,
    String userId,
    String workspaceId,
    String projectId,
    String clusterId,
    String plan,
    String provider,
    String region,
    String clientId,
    Instant creationDate,
    String name,
    String type,
    Boolean publish,
    String protocol,
    Map<String, String> labels,
    List<String> geoIp,
    List<String> trustedIps,
    String host,
    String hostname,
    Integer port,
    String tlsMode,
    List<String> tlsAlpns,
    String tlsMinVersion,
    List<String> tlsCiphers,
    Boolean mtlsAuth,
    HttpCors httpCors,
    String httpVersion,
    Boolean httpUseTls,
    Boolean upstreamTls,
    Boolean datagramGuaranteedDelivery,
    Boolean allowCrossRegionRouting,
    Boolean tokenAuth,
    Boolean rstreamAuth,
    Boolean challengeMode) {
  public ListedTunnel {
    labels = labels == null ? null : Map.copyOf(labels);
    geoIp = geoIp == null ? null : List.copyOf(geoIp);
    trustedIps = trustedIps == null ? null : List.copyOf(trustedIps);
    tlsAlpns = tlsAlpns == null ? null : List.copyOf(tlsAlpns);
    tlsCiphers = tlsCiphers == null ? null : List.copyOf(tlsCiphers);
  }
}
