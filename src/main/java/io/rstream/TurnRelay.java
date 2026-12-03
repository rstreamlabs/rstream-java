package io.rstream;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Relay hostname, credential realm and service ports for local TURN derivation. */
public record TurnRelay(String domain, String realm, int port, int tlsPort) {
  private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");

  public TurnRelay {
    domain = dnsName(domain);
    realm = dnsName(realm);
    if (port < 1 || port > 65535 || tlsPort < 1 || tlsPort > 65535)
      throw new IllegalArgumentException("Invalid TURN port.");
  }

  public TurnRelay(String domain, String realm) {
    this(domain, realm, 3478, 5349);
  }

  private static String dnsName(String value) {
    if (value == null || value.isBlank() || value.length() > 253)
      throw new IllegalArgumentException("Invalid TURN DNS name.");
    value = value.strip().toLowerCase(Locale.ROOT);
    for (var label : value.split("\\.", -1))
      if (!LABEL.matcher(label).matches())
        throw new IllegalArgumentException("Invalid TURN DNS name.");
    return value;
  }

  List<String> urls() {
    return List.of(
        "turn:" + domain + ":" + port + "?transport=udp",
        "turn:" + domain + ":" + port + "?transport=tcp",
        "turns:" + domain + ":" + tlsPort + "?transport=udp",
        "turns:" + domain + ":" + tlsPort + "?transport=tcp");
  }
}
