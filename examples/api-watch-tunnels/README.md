# Watch online tunnels

Select an [Engine context](../../docs/001-configuration.md) that can list tunnels,
then run the example from the repository root.

```sh
mvn -f examples/api-watch-tunnels/pom.xml compile exec:java
```

Start or stop a tunnel in another terminal. Each update prints the complete
visible list. A lost connection marks the previous list as last known until
the Engine supplies a fresh snapshot. Stop the example with Ctrl+C.
