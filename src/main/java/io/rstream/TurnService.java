package io.rstream;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class TurnService implements AutoCloseable {
  private final ResolvedClientOptions config;
  private final ScheduledExecutorService scheduler;
  private final Set<EngineRequest> requests = new HashSet<>();
  private final boolean certificate;
  private boolean closed;
  private final java.util.function.Supplier<EngineApiEndpoint> certificateEndpoint;

  TurnService(
      ResolvedClientOptions config,
      ScheduledExecutorService scheduler,
      java.util.function.Supplier<EngineApiEndpoint> endpoint) {
    this.certificateEndpoint = endpoint;
    this.config = config;
    this.scheduler = scheduler;
    this.certificate =
        config.tls() != null
            && config.tls().certFile() != null
            && !config.tls().certFile().isBlank();
  }

  TurnCredentials create(TurnOptions options, JsonNode project) {
    var request = new EngineRequest();
    synchronized (this) {
      if (closed)
        throw new RstreamException("rstream client is closed.", "ERR_RSTREAM_CLIENT_CLOSED");
      requests.add(request);
    }
    try (request) {
      var deadline =
          scheduler.schedule(
              request::close, config.operationTimeout().toMillis(), TimeUnit.MILLISECONDS);
      try {
        return obtain(request, options, project);
      } finally {
        deadline.cancel(false);
      }
    } catch (IOException error) {
      throw new RstreamException(
          "Could not obtain TURN credentials.", "ERR_RSTREAM_CREDENTIAL_IO", error);
    } finally {
      synchronized (this) {
        requests.remove(request);
      }
    }
  }

  private TurnCredentials obtain(EngineRequest request, TurnOptions opts, JsonNode project)
      throws IOException {
    var endpoint = config.projectEndpoint();
    var engine = config.engine();
    if (endpoint != null) EngineTokenGrant.reference(endpoint);
    if (project != null
        && (endpoint == null || !endpoint.equals(project.path("endpoint").textValue())))
      project = null;
    if (engine == null && project != null)
      engine = RstreamApiClient.engineFromProject(project, config.region());
    var host = engine == null ? null : EngineAddress.parse(engine).host().split("\\.", 2)[0];
    if (endpoint != null && host != null && !endpoint.equalsIgnoreCase(host))
      throw new IllegalArgumentException("The selected Engine must match the TURN project.");
    var token = config.noToken() ? null : config.token();
    if (opts.application != null && (certificate || token != null))
      throw new IllegalArgumentException("Configure one identity for TURN credentials.");
    if (!certificate && token == null && opts.application == null)
      throw new IllegalArgumentException("TURN credentials require an authenticated identity.");
    var mode = opts.mode;
    if (mode == TurnOptions.Mode.CONTROL_PLANE && (certificate || endpoint == null))
      throw new IllegalArgumentException(
          "Control plane issuance requires a managed project and a bearer or application identity.");
    if (mode == TurnOptions.Mode.ENGINE && engine == null)
      throw new IllegalArgumentException("Engine issuance requires a configured Engine.");
    if (mode == TurnOptions.Mode.AUTO || mode == TurnOptions.Mode.LOCAL) {
      var local = derive(request, opts, project, endpoint, token);
      if (local != null) return local;
      if (mode == TurnOptions.Mode.LOCAL)
        throw new IllegalArgumentException(
            "Local TURN requires an eligible identity, project, relay and any application public key.");
    }
    return issue(request, opts, engine, endpoint, token);
  }

  private TurnCredentials derive(
      EngineRequest request, TurnOptions opts, JsonNode project, String endpoint, String token)
      throws IOException {
    if (certificate || endpoint == null) return null;
    TurnRelay relay = opts.relay;
    if (relay == null)
      relay = relay(project != null ? project : EngineJson.JSON.valueToTree(config.turnMetadata()));
    if (relay != null) {
      if (token != null) {
        var local =
            LocalTurn.personal(
                token, endpoint, relay, opts.lifetime, Instant.now().getEpochSecond());
        if (local != null) return local;
      }
      if (opts.application != null) {
        var key = opts.publicKeyHex;
        if (key == null && opts.mode == TurnOptions.Mode.AUTO) {
          try {
            key =
                CredentialHttp.publicKey(
                    request,
                    CredentialHttp.authority(config.apiUrl())
                        .resolve("/keyrings/turn/" + relay.realm() + ".spki.der.hex"));
          } catch (CredentialHttp.Unavailable ignored) {
            /* Continue with issuance on the selected project. */
          }
        }
        if (key != null)
          return LocalTurn.application(
              opts.application,
              endpoint,
              relay,
              opts.lifetime,
              key,
              Instant.now().getEpochSecond());
      }
    }
    return null;
  }

  private TurnCredentials issue(
      EngineRequest request, TurnOptions opts, String engine, String endpoint, String token)
      throws IOException {
    if (opts.application != null)
      token =
          opts.application.sign(
              Map.of("permissions", java.util.List.of("turn.credentials.create")),
              Duration.ofMinutes(1));
    Map<String, Object> body = Map.of("ttlSeconds", EngineTokenGrant.seconds(opts.lifetime));
    boolean managed =
        opts.mode == TurnOptions.Mode.CONTROL_PLANE
            || config.managedIdentity()
            || opts.application != null;
    if (managed && opts.mode != TurnOptions.Mode.ENGINE && !certificate && endpoint != null) {
      try {
        return issued(
            CredentialHttp.post(
                request,
                CredentialHttp.authority(config.apiUrl())
                    .resolve(
                        "/api/projects/tunnels/resolve/" + endpoint + "/turn-server/credentials"),
                CredentialHttp.trust(),
                null,
                config.controlPlaneHeaders(),
                token,
                body));
      } catch (CredentialHttp.Unavailable unavailable) {
        if (opts.mode != TurnOptions.Mode.AUTO || engine == null || request.isClosed())
          throw unavailable;
      }
    }
    if (engine == null) {
      if (opts.mode == TurnOptions.Mode.AUTO && !certificate && endpoint != null && !managed)
        throw new IllegalArgumentException(
            "Set an Engine address or an API URL for a managed bearer.");
      throw new IllegalArgumentException("Configure the Engine address for this identity.");
    }
    var address = "https://" + EngineAddress.parse(engine).authority();
    if (certificate) {
      var selected = certificateEndpoint.get();
      return issued(
          CredentialHttp.post(
              request,
              selected.resolve(request).resolve("/api/turn-server/credentials"),
              selected.identity,
              selected.peerName(),
              Map.of(),
              null,
              body));
    }
    var tls = config.tls();
    var trust =
        TlsSupport.context(
            TlsOptions.builder().caFile(tls == null ? null : tls.caFile()).build(), false);
    return issued(
        CredentialHttp.post(
            request,
            URI.create(address + "/api/turn-server/credentials"),
            trust,
            tls == null ? null : tls.serverName(),
            Map.of(),
            token,
            body));
  }

  private static TurnRelay relay(JsonNode info) {
    if (info == null || !info.path("turnRealm").isTextual()) return null;
    var host = info.path("turnDomain").textValue();
    if (host == null) host = info.path("domain").textValue();
    if (host == null) return null;
    return new TurnRelay(
        host,
        info.path("turnRealm").textValue(),
        port(info, "turnPort", 3478),
        port(info, "turnsPort", 5349));
  }

  private static int port(JsonNode info, String key, int fallback) {
    var port = info.get(key);
    if (port == null || port.isNull()) return fallback;
    if (!port.isIntegralNumber() || !port.canConvertToInt())
      throw new IllegalArgumentException("Invalid configured TURN port.");
    return port.intValue();
  }

  static TurnCredentials issued(JsonNode value) {
    if (value == null
        || !value.path("ttl").isIntegralNumber()
        || !value.path("ttl").canConvertToInt()
        || !value.path("urls").isArray()) throw EngineJson.invalid("Invalid TURN response.");
    var urls = new ArrayList<String>();
    for (var url : value.path("urls")) {
      if (!url.isTextual()) throw EngineJson.invalid("Invalid TURN URL.");
      urls.add(url.textValue());
    }
    return new TurnCredentials(
        value.path("username").textValue(),
        value.path("credential").textValue(),
        urls,
        Duration.ofSeconds(value.path("ttl").intValue()));
  }

  @Override
  public void close() {
    Set<EngineRequest> active;
    synchronized (this) {
      closed = true;
      active = Set.copyOf(requests);
    }
    active.forEach(EngineRequest::close);
  }
}
