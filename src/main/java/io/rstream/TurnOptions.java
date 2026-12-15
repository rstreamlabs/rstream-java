package io.rstream;

import java.time.Duration;

/** Optional relay data or backend application identity used to obtain TURN credentials. */
public final class TurnOptions {
  /** LOCAL never fetches a relay key. Explicit authorities never fall back. */
  public enum Mode {
    AUTO,
    LOCAL,
    ENGINE,
    CONTROL_PLANE
  }

  final Mode mode;
  final TurnRelay relay;
  final Duration lifetime;
  final ApplicationCredentials application;
  final String publicKeyHex;

  private TurnOptions(Builder builder) {
    mode = builder.mode;
    relay = builder.relay;
    lifetime = builder.lifetime;
    application = builder.application;
    publicKeyHex = builder.publicKeyHex;
    EngineTokenGrant.seconds(lifetime);
    if (publicKeyHex != null && application == null)
      throw new IllegalArgumentException("A TURN public key requires application credentials.");
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {
    private Mode mode = Mode.AUTO;
    private TurnRelay relay;
    private Duration lifetime = Duration.ofMinutes(10);
    private ApplicationCredentials application;
    private String publicKeyHex;

    private Builder() {}

    public Builder mode(Mode value) {
      mode = java.util.Objects.requireNonNull(value);
      return this;
    }

    public Builder relay(TurnRelay value) {
      relay = value;
      return this;
    }

    public Builder lifetime(Duration value) {
      lifetime = value;
      return this;
    }

    public Builder application(ApplicationCredentials value) {
      application = value;
      return this;
    }

    public Builder serverPublicKeyHex(String value) {
      publicKeyHex = value;
      return this;
    }

    public TurnOptions build() {
      return new TurnOptions(this);
    }
  }
}
