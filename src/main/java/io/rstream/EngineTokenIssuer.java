package io.rstream;

import java.time.Duration;

/** Issues short-lived project grants from one backend identity. */
@FunctionalInterface
public interface EngineTokenIssuer {
  String createToken(EngineTokenGrant grant, Duration lifetime);

  /** Prefer an application key. Delegate only with a managed bearer. */
  static EngineTokenIssuer fromEnv() {
    return ConfigResolver.tokenIssuer(System.getenv());
  }
}
