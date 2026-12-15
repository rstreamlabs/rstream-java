# Configuration

The Java SDK resolves configuration in the same order as the other rstream SDKs:

1. Explicit `ClientOptions` values.
2. Environment variables.
3. The selected context in `~/.rstream/config.yaml`.
4. SDK defaults.

The default config path is:

```text
~/.rstream/config.yaml
```

Set `RSTREAM_CONFIG` to use another file.

## Environment variables

| Variable | Purpose |
| --- | --- |
| `RSTREAM_CONFIG` | Config file path. |
| `RSTREAM_CONTEXT` | Context name to load from the config file. |
| `RSTREAM_ENGINE` | Engine host and optional port. |
| `RSTREAM_AUTHENTICATION_TOKEN` | Data-plane authentication token. |
| `RSTREAM_MTLS_CERT_FILE` | mTLS client certificate path. |
| `RSTREAM_MTLS_KEY_FILE` | mTLS client key path. |
| `RSTREAM_API_URL` | Control plane API URL for managed project discovery. |
| `RSTREAM_REGION` | Authorized region to select for a managed project. |
| `RSTREAM_CONTROL_PLANE_HEADERS` | Additional Control plane request headers encoded as a JSON object. |
| `RSTREAM_TUNNEL_TRANSPORT` | `auto`, `tls`, or `quic`. Java maps `auto` to TLS and rejects explicit `quic`. |
| `RSTREAM_QUIC_TRANSPORT` | Legacy selector. Prefer `RSTREAM_TUNNEL_TRANSPORT`. |

The SDK also accepts `RSTREAM_ENGINE_ADDRESS` for compatibility with older local
SDK workflows. Prefer `RSTREAM_ENGINE` in new code.

Region selection requires a managed project endpoint and cannot be combined
with an explicit engine override. Control plane headers may satisfy a separate
deployment access layer. Authentication, forwarding, and hop-by-hop headers are
reserved; malformed values and case-insensitive duplicates are rejected before
network I/O.

## Config file

```yaml
version: 1
defaults:
  context:
    name: production
contexts:
  - name: production
    apiUrl: https://rstream.io
    projectEndpoint: my-project
    auth:
      token:
        storage:
          kind: inline
          value: eyJ...
```

Engine TLS settings can be carried through the shared `transport.tls` block:

```yaml
contexts:
  - name: local
    engine: localhost:9443
    transport:
      tls:
        caFile: /path/to/engine-ca.pem
        serverName: localhost
```

`transport.tls.insecureSkipVerify` is parsed for local test engines. Use a CA
file for normal environments.

Use `transport.mode: auto` in shared YAML. The Java runtime currently implements
TLS only, so the default `auto` mode resolves to TLS. An explicit `quic` request
fails during configuration resolution instead of being silently downgraded.
Legacy `transport.useQuic` remains readable.

If an explicit engine override is provided, stored tokens or stored mTLS
credentials from another context are refused. Pass an explicit token, explicit
mTLS files, or `noToken(true)` for local unauthenticated engines.

`readConfigFile(false)` disables YAML config loading but still validates
explicit options and environment variables. This is useful in tests, containers,
and single-purpose services where the engine address and credentials are
injected directly.

## Authentication

Token authentication and mTLS authentication are mutually exclusive for a runtime
connection. If `RSTREAM_MTLS_CERT_FILE` and `RSTREAM_MTLS_KEY_FILE` are set, do
not also set `RSTREAM_AUTHENTICATION_TOKEN`.

Both mTLS file variables must be set together. The Java SDK currently expects an
X.509 certificate chain and an unencrypted PKCS#8 private key file. Inline mTLS
material from the shared config file is rejected; use certificate and key files
instead.

Stored tokens from the CLI config are only reused for the selected context. When
an explicit engine override points to a different engine, the SDK fails closed
instead of accidentally sending a stored token to the wrong endpoint.

## Engine address format

Use a host and optional port:

```text
engine.example.test:443
```

Do not include a URL scheme, path, query string, fragment, username, or password
in `RSTREAM_ENGINE` or the `engine` config field.

## Unsupported config

The Java SDK supports bytestream tunnels. It rejects unsupported transport
or credential storage settings instead of ignoring them:

- QUIC transport.
- Datagram tunnels.
- SOCKS or custom proxy transport.
- Custom DNS transport settings.
- Keychain, PKCS#11, external mTLS signers (`auth.mtls.storage.kind: exec`),
  or other external credential stores.

The `exec` backend is supported by the Go SDK and CLI. Selecting a context or
environment that uses it raises `ERR_RSTREAM_UNSUPPORTED_MTLS_STORAGE` before
connecting; this SDK never executes the configured helper. Other contexts in the
same configuration file remain usable.

## Client and TLS options

Build `ClientOptions` and pass it to `new RstreamClient(options)`. Construction
resolves no connection; keep the resulting `AutoCloseable` client for the
application lifetime and use try-with-resources for its controls and streams.

| Builder method | Default | Meaning |
| --- | --- | --- |
| `configPath`, `context`, `readConfigFile` | shared path/default; `true` | Select a CLI profile or disable YAML loading. Environment and explicit validation still apply. |
| `engine`, `projectEndpoint`, `apiUrl`, `region` | resolved context | Direct Engine authority or managed endpoint resolution. Region requires managed metadata and no explicit Engine. |
| `token`, `noToken`, `requireToken` | resolved identity; unset; `false` | Explicit token, suppress stored tokens, or require an authenticated identity. Token and mTLS cannot be combined. |
| `controlPlaneHeaders` | empty map | Deployment-access headers with reserved-header validation. |
| `connectTimeout`, `operationTimeout` | 15 / 30 seconds | Positive connection and protocol-operation budgets; not an application request timeout. |
| `heartbeat`, `heartbeatInterval` | `true` / 5 seconds | Control admission liveness; 1 second–5 minutes at millisecond precision when enabled. |
| `zeroRtt` | `true` | rstream stream-handshake optimization, not TLS early data. |
| `tls` | verified system trust | `TlsOptions.builder()` for trust and certificate identity. |

`TlsOptions` supports `caFile`, `serverName`, `certFile`, `keyFile` and
`insecureSkipVerify` (default false). When you set `caFile`, its certificates
replace the JDK's default trust anchors for the Engine connection.
`serverName` sets the verification identity and sends SNI for a DNS name.
The file certificate and unencrypted PKCS#8 key must be a pair.
Keep verification enabled outside isolated synthetic fixtures.
Deployed services need their own project-scoped
identity; do not copy a developer's personal CLI config.

Transport selection is an environment/YAML setting in this Java API, not a
`ClientOptions` builder method. `auto` selects the supported TLS runtime.

## Backend credentials

A trusted service can issue a short-lived Engine token for one project. The
grant below lets the recipient list tunnel IDs and names. Use the project ID
for the grant and keep the signing key on the server.

```java
var issuer = EngineTokenIssuer.fromEnv();
var grant = EngineTokenGrant.forProject(projectId).listTunnels("id", "name").build();
var token = issuer.createToken(grant, Duration.ofMinutes(1));
```

With `RSTREAM_CLIENT_ID` and `RSTREAM_CLIENT_SECRET`, the issuer signs locally.
Otherwise it uses a managed context or a bearer configured with
`RSTREAM_AUTHENTICATION_TOKEN` and `RSTREAM_API_URL`. Delegation requires
`account.tokens.create`. To choose the authority explicitly, use
`ApplicationCredentials.signToken` or `RstreamApiClient.createToken`.

`client.createTurnCredentials()` returns the ICE URLs and short-lived relay
credentials. With relay settings, the client can derive credentials locally
from an expiring personal access token (PAT) that indicates
`turn.relay.allocate`. Older tokens may lack this information and require
an issuer. A service can also supply an application identity through
`TurnOptions`. Managed projects can request issuance from the Control plane.
When supplying a bearer directly, set the API URL to allow managed issuance.
Otherwise the client uses the configured Engine. Certificate-only devices
always use their Engine.

To require offline derivation, pass `TurnOptions.builder().mode(TurnOptions.Mode.LOCAL).build()`.
An application also needs the relay and its public key. The `ENGINE` and
`CONTROL_PLANE` modes contact only the selected authority.
