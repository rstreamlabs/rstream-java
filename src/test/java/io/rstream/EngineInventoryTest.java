package io.rstream;

import static org.assertj.core.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

final class EngineInventoryTest {
  private static List<InventoryEvent> events(String input) throws Exception {
    var seen = new ArrayList<InventoryEvent>();
    EngineEventReader.consume(
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        InventoryFilter.all(),
        seen::add);
    return seen;
  }

  @Test
  void parsesStructuredMultilineDataAndProjectedRowsInDeliveryOrder() throws Exception {
    String data =
        "\ufeff: heartbeat\r\n\r\nevent: message\r\ndata: {\"type\":\"state.initial\",\r\ndata: \"object\":{\"snapshot_at\":\"2026-01-01T00:00:00Z\",\"clients\":[{},{}],\"tunnels\":[]}}\r\n\r\n";
    data += EngineInventoryIT.frame("webtty.session.created", "{}");
    data += EngineInventoryIT.frame("client.updated", "{\"id\":\"a\",\"status\":\"online\"}");
    data += EngineInventoryIT.frame("client.deleted", "{\"id\":\"a\"}");
    data += "data: partial";
    var sequence = events(data);
    assertThat(sequence).hasSize(3);
    var state = new InventoryState();
    var first = state.accept(sequence.get(0));
    assertThat(first.clients()).hasSize(2);
    assertThat(first.clients().get(0).id()).isNull();
    assertThat(state.accept(sequence.get(1)).clients()).hasSize(3);
    assertThat(state.accept(sequence.get(2)).clients()).isEqualTo(first.clients());
    assertThat(state.disconnected().stale()).isTrue();
    assertThat(state.disconnected()).isNull();
    assertThatThrownBy(() -> state.accept(sequence.get(1))).isInstanceOf(ProtocolException.class);
  }

  @Test
  void rejectsBadFramesAndKeepsFalseAndHiddenFieldsDistinct() {
    assertThatThrownBy(() -> events(EngineInventoryIT.frame("tunnel.deleted", "{\"id\":\"x\"}")))
        .isInstanceOf(ProtocolException.class);
    assertThatThrownBy(() -> events(EngineInventoryIT.snapshot("null", "[]")))
        .isInstanceOf(ProtocolException.class);
    assertThatThrownBy(() -> events(EngineInventoryIT.snapshot("[]", "[{\"publish\":\"false\"}]")))
        .isInstanceOf(ProtocolException.class);
    assertThatThrownBy(() -> events(EngineInventoryIT.snapshot("[]", "[{\"id\":42}]")))
        .isInstanceOf(ProtocolException.class);
    assertThatThrownBy(() -> events(EngineInventoryIT.snapshot("[]", "[{\"status\":1}]")))
        .isInstanceOf(ProtocolException.class);
  }

  @Test
  void encodesExactFiltersIncludingLabelPresenceAndExplicitFalse() {
    var labels = new HashMap<String, String>();
    labels.put("rack", null);
    labels.put("site", "São & west");
    var filter = TunnelFilter.builder().publish(false).labels(labels).id("ab/c").build();
    labels.clear();
    var json =
        URLDecoder.decode(
            EngineJson.query(InventoryFilter.tunnels(filter)).substring(8), StandardCharsets.UTF_8);
    var body = EngineJson.parse(json.getBytes(StandardCharsets.UTF_8));
    assertThat(body.has("clients")).isFalse();
    assertThat(body.at("/tunnels/labels/rack").isNull()).isTrue();
    assertThat(body.at("/tunnels/labels/site").textValue()).isEqualTo("São & west");
    assertThat(body.at("/tunnels/publish").isBoolean()).isTrue();
    assertThat(body.at("/tunnels/publish").booleanValue()).isFalse();
  }

  @Test
  void acceptsOnlyAuthoritativeHttpsDiscoveryForTheSameProject() {
    var source = URI.create("https://team.engine.example");
    for (var candidate :
        List.of(
            "http://team.mtls.example/api",
            "https://other.mtls.example/api",
            "https://u@team.mtls.example/api",
            "https://team.mtls.example/api?key=x",
            "https://team.mtls.example:0/api",
            "https://team.mtls.example/api%2fother")) {
      var doc = EngineJson.JSON.createObjectNode();
      doc.put("version", 1);
      doc.put("projectEndpoint", "team");
      doc.putArray("capabilities").add("engine-api-mtls");
      doc.put("mtlsApiUrl", candidate);
      assertThatThrownBy(() -> EngineApiEndpoint.target(doc, source))
          .as(candidate)
          .isInstanceOf(ProtocolException.class);
    }
    assertThat(EngineApiEndpoint.lifetime("max-age=120", "50")).isEqualTo(70);
    assertThat(EngineApiEndpoint.lifetime("max-age=120,no-store", null)).isZero();
  }
}
