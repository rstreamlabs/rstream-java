package io.rstream;

/** Engine metadata returned during the control-channel handshake. */
public record ServerDetails(
    String agent,
    String channel,
    String version,
    String plan,
    String provider,
    String region,
    String update,
    java.util.List<String> guestMethods) {
  public ServerDetails(
      String agent,
      String channel,
      String version,
      String plan,
      String provider,
      String region,
      String update) {
    this(agent, channel, version, plan, provider, region, update, java.util.List.of());
  }

  public ServerDetails {
    guestMethods = java.util.List.copyOf(guestMethods);
  }
}
