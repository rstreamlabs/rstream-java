# Published HTTP server

Serves HTTP directly from accepted rstream streams. No local HTTP server is
started.

From the repository root, install the SDK and launch the example.

```sh
mvn -DskipTests install
mvn -f examples/published-http-server/pom.xml compile exec:java
```

The server uses the [selected project or Engine context](../../docs/000-getting-started.md#configure-access).
Open the printed forwarding address to receive the server's hostname.
Stop the process with Ctrl+C.

The default address is public. To require an email code, set
`PREVIEW_GUEST_EMAIL` to a single recipient before starting the process.
An empty value or an Engine without email support stops the example.
The recipient enters the code in the browser without an rstream account.
