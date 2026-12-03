package io.rstream;

import java.time.Duration;
import java.util.List;

/** A short-lived ICE credential with its relay URLs and remaining lifetime. */
public record TurnCredentials(
    String username, String credential, List<String> urls, Duration lifetime) {
  public TurnCredentials {
    if (username == null
        || username.isEmpty()
        || username.length() > 512
        || credential == null
        || credential.isEmpty()
        || credential.length() > 1024)
      throw new IllegalArgumentException("Invalid issued TURN credential.");
    EngineTokenGrant.seconds(lifetime);
    urls = List.copyOf(urls);
    if (urls.isEmpty()
        || urls.size() > 16
        || urls.stream()
            .anyMatch(
                url -> url.length() > 2048 || !url.matches("(?:turn|turns|stun|stuns):[^\\s]+")))
      throw new IllegalArgumentException("Invalid issued TURN URLs.");
  }

  @Override
  public String toString() {
    return "TurnCredentials[urls=" + urls + ", lifetime=" + lifetime + "]";
  }
}
