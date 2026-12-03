package io.rstream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

final class EngineJson {
  private EngineJson() {}

  static final ObjectMapper JSON = mapper();

  private static ObjectMapper mapper() {
    var module = new SimpleModule();
    module.addDeserializer(
        Instant.class,
        new JsonDeserializer<Instant>() {
          @Override
          public Instant deserialize(JsonParser input, DeserializationContext context)
              throws IOException {
            if (!input.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_STRING))
              throw invalid("Expected an Engine timestamp.");
            try {
              return Instant.parse(input.getText());
            } catch (DateTimeParseException error) {
              throw invalid("Invalid Engine timestamp.");
            }
          }
        });
    var mapper =
        JsonMapper.builder()
            .addModule(module)
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    mapper.setDefaultPropertyInclusion(
        JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS));
    for (var shape :
        List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
      mapper.coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail);
    return mapper;
  }

  static ProtocolException invalid(String message) {
    return new ProtocolException(message, "ERR_RSTREAM_ENGINE_INVENTORY");
  }

  static String query(Object value) {
    try {
      return "?params=" + URLEncoder.encode(JSON.writeValueAsString(value), StandardCharsets.UTF_8);
    } catch (IOException error) {
      throw new IllegalArgumentException("Invalid Engine inventory filters.", error);
    }
  }

  static JsonNode parse(byte[] value) {
    try {
      return JSON.readTree(value);
    } catch (IOException error) {
      throw new ProtocolException("Invalid Engine JSON.", "ERR_RSTREAM_ENGINE_INVENTORY", error);
    }
  }

  static <T> List<T> rows(JsonNode array, Class<T> type) {
    if (array == null || !array.isArray()) throw invalid("Expected an Engine inventory array.");
    var rows = new ArrayList<T>(array.size());
    for (var row : array) rows.add(object(row, type));
    return List.copyOf(rows);
  }

  private static <T> T object(JsonNode value, Class<T> type) {
    if (value == null || !value.isObject()) throw invalid("Expected an Engine inventory object.");
    try {
      return JSON.treeToValue(value, type);
    } catch (IOException error) {
      throw new ProtocolException(
          "Invalid Engine inventory fields.", "ERR_RSTREAM_ENGINE_INVENTORY", error);
    }
  }

  static InventoryEvent event(byte[] value, InventoryFilter filter) {
    var root = parse(value);
    if (root == null || !root.isObject() || !root.path("type").isTextual())
      throw invalid("Expected an Engine event type.");
    var type = root.get("type").textValue();
    var body = root.path("object");
    if (type.equals("state.initial")) {
      var metadata = object(root, InventoryEvent.Metadata.class);
      var initial = object(body, InitialFields.class);
      if (initial.snapshotAt() == null) throw invalid("Expected a snapshot timestamp.");
      return new InventoryEvent.Initial(
          metadata,
          initial.snapshotAt(),
          filter.clients() == null ? List.of() : rows(body.get("clients"), ListedClient.class),
          filter.tunnels() == null ? List.of() : rows(body.get("tunnels"), ListedTunnel.class));
    }
    boolean client = type.startsWith("client.");
    if (client ? filter.clients() == null : !type.startsWith("tunnel.") || filter.tunnels() == null)
      return null;
    var change =
        switch (type) {
          case "client.created", "tunnel.created" -> InventoryEvent.Change.CREATED;
          case "client.updated", "tunnel.updated" -> InventoryEvent.Change.UPDATED;
          case "client.deleted", "tunnel.deleted" -> InventoryEvent.Change.DELETED;
          default -> null;
        };
    if (change == null) return null;
    var metadata = object(root, InventoryEvent.Metadata.class);
    return client
        ? new InventoryEvent.ClientChanged(metadata, change, object(body, ListedClient.class))
        : new InventoryEvent.TunnelChanged(metadata, change, object(body, ListedTunnel.class));
  }

  private record InitialFields(Instant snapshotAt) {}
}
