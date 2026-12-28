# Run a first Java application

Build a first HTTP application with the published SDK, or use a checkout
to test source changes and run the framework examples. Both use Java 17
or newer. The Maven commands need Maven 3.9 or newer. To exercise a
published service, use a context that permits HTTP publication.

## Configure access

With the [rstream CLI](https://rstream.io/docs/getting-started/installation) installed, sign in and approve the request in the browser.

```sh
rstream login
```

List the projects available to this identity.

```sh
rstream project list
```

If the list is empty, open the workspace in the [Dashboard](https://rstream.io/dashboard).
Workspace owners and admins can select **Create new project**. A Basic project
supports this HTTP example. Other members can ask an owner or admin for access
to an existing project. If the CLI login was limited to specific projects, run
`rstream login` again to include the intended project. Run `rstream project list`
again after gaining access.

Choose a project that allows HTTP publication. Replace `my-project-endpoint`
with its `ENDPOINT` value.

```sh
rstream project use my-project-endpoint
```

`RstreamClient.fromEnv()` reads that selected context. For Community Edition, select the [direct Engine context](https://rstream.io/docs/tunnels/self-hosted/deployment#agent-context). For a deployed service, use a [provisioned identity](001-configuration.md).

For self-hosted deployments, [upgrade the Engine](https://rstream.io/docs/tunnels/self-hosted/operations#upgrades) before updating the SDK. If `EngineException.engineCode()` returns `2030` on connection, use the last working SDK until a compatible Engine is running.

## Create the application

Create a directory with a `pom.xml` and a source folder:

```sh
mkdir -p rstream-hello/src/main/java
cd rstream-hello
```

Save this as `pom.xml`:

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>example</groupId>
  <artifactId>rstream-hello</artifactId>
  <version>1.0.0</version>
  <properties>
    <maven.compiler.release>17</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>
  <dependencies>
    <dependency>
      <groupId>io.rstream</groupId>
      <artifactId>rstream</artifactId>
      <version>0.8.0</version>
    </dependency>
  </dependencies>
  <build>
    <plugins>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-compiler-plugin</artifactId>
        <version>3.16.0</version>
      </plugin>
      <plugin>
        <groupId>org.codehaus.mojo</groupId>
        <artifactId>exec-maven-plugin</artifactId>
        <version>3.7.0</version>
        <configuration>
          <mainClass>PublishedTunnel</mainClass>
        </configuration>
      </plugin>
    </plugins>
  </build>
</project>
```

Save the server as `src/main/java/PublishedTunnel.java`.

```java
import io.rstream.CreateTunnelOptions;
import io.rstream.HttpVersion;
import io.rstream.RstreamClient;
import io.rstream.RstreamHttpResponse;
import io.rstream.TunnelProtocol;

public final class PublishedTunnel {
  public static void main(String[] args) throws Exception {
    try (var client = RstreamClient.fromEnv();
        var control = client.connect();
        var tunnel =
            control.createTunnel(
                CreateTunnelOptions.builder()
                    .protocol(TunnelProtocol.HTTP)
                    .httpVersion(HttpVersion.HTTP_1_1)
                    .publish(true)
                    .build())) {
      System.out.println(tunnel.forwardingAddress());
      tunnel.serveHttp(request -> RstreamHttpResponse.text(200, "Hello from rstream")).join();
    }
  }
}
```

Build and run the application from the directory containing `pom.xml`.

```sh
mvn compile exec:java
```

Open the printed HTTPS forwarding address. Expect HTTP 200 and
`Hello from rstream`. Use the [required caller credential](https://rstream.io/docs/tunnels/http-tunnels/authentication)
for a protected endpoint. With a private CA, trust it in your HTTP
client and use the printed hostname. Stop the console process with
Ctrl+C.

## Build the checkout

Clone the repository to build and test the SDK itself. Maven resolves
and runs the Protobuf compiler, so the normal build needs the JDK and
Maven.

```sh
git clone https://github.com/rstreamlabs/rstream-java.git
cd rstream-java
mvn install
```

This runs local checks and installs the checkout's SDK in
the local Maven repository. It needs no Engine. Select the context described above
and run a program from the [example catalog](../examples/README.md).
For formatting and contribution checks, use the JDK specified in
[Contributing](../CONTRIBUTING.md#local-setup).

## Continue the integration

The try-with-resources block owns the client, control connection and tunnel. In a larger service, tie those resources to the application's lifecycle rather than creating a new tunnel for every request. [Tunnels](002-tunnels.md) covers private dialing, local forwarding, async operations and shutdown.
