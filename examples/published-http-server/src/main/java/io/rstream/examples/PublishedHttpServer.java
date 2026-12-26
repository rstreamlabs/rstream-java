package io.rstream.examples;

import io.rstream.CreateTunnelOptions;
import io.rstream.GuestAccess;
import io.rstream.HttpVersion;
import io.rstream.TunnelAuth;
import java.util.List;
import io.rstream.RstreamClient;
import io.rstream.RstreamHttpResponse;
import io.rstream.TunnelProtocol;
import java.net.InetAddress;

public final class PublishedHttpServer {
  private PublishedHttpServer() {}

  public static void main(String[] args) throws Exception {
    try (var client = RstreamClient.fromEnv();
        var control = client.connect()) {
      // RstreamClient.fromEnv reads the selected rstream context, like the CLI.
      var email = System.getenv("PREVIEW_GUEST_EMAIL");
      var auth = email == null ? null : TunnelAuth.builder()
          .guest(GuestAccess.email(List.of(email), List.of())).build();
      var tunnel =
          control.createTunnel(
              CreateTunnelOptions.builder()
                  .protocol(TunnelProtocol.HTTP)
                  .httpVersion(HttpVersion.HTTP_1_1)
                  .publish(true)
                  .auth(auth)
                  .build());
      System.out.println("Forwarding address: " + tunnel.forwardingAddress());
      // serveHttp accepts rstream streams and handles HTTP in this process.
      tunnel.serveHttp(request -> RstreamHttpResponse.text(200, InetAddress.getLocalHost().getHostName())).join();
    }
  }
}
