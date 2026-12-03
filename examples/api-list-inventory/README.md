# List online clients and tunnels

Select an [Engine context](../../docs/001-configuration.md) with inventory access.
From the repository root, run the example after installing the checkout build.

```sh
mvn -f examples/api-list-inventory/pom.xml compile exec:java
```

The example prints one line for each visible online resource. Add
`-Dexec.args=tunnels` or `-Dexec.args=clients` to query a single category.
