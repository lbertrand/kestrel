package com.acme.orders.notification;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import io.kestrel.media.MediaCodec;
import io.kestrel.media.MediaWriter;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.media.json.JsonTypes;

public record OrderNotification(
    long orderId, String sku, int quantity, String customerId, String status) {

  private static final JsonCodec<Map<String, Object>> MAP_CODEC =
      JsonCodec.of(JsonTypes.mapOf(Object.class));

  public static final MediaCodec<OrderNotification> CODEC =
      new MediaCodec<>() {
        @Override
        public String contentType() {
          return "application/json";
        }

        @Override
        public OrderNotification read(InputStream in) {
          Map<String, Object> m = MAP_CODEC.read(in);
          return new OrderNotification(
              ((Number) m.getOrDefault("orderId", 0)).longValue(),
              String.valueOf(m.getOrDefault("sku", "")),
              ((Number) m.getOrDefault("quantity", 0)).intValue(),
              String.valueOf(m.getOrDefault("customerId", "")),
              String.valueOf(m.getOrDefault("status", "")));
        }

        @Override
        public void write(OrderNotification value, OutputStream out) {
          try {
            out.write(value.toJson().getBytes(StandardCharsets.UTF_8));
          } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize OrderNotification", ex);
          }
        }
      };

  public static final MediaWriter<List<OrderNotification>> LIST_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return "application/json";
        }

        @Override
        public void write(List<OrderNotification> values, OutputStream out) {
          try {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < values.size(); i++) {
              if (i > 0) {
                sb.append(',');
              }
              sb.append(values.get(i).toJson());
            }
            sb.append(']');
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
          } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize notifications list", ex);
          }
        }
      };

  public String toJson() {
    return "{\"orderId\":"
        + orderId
        + ",\"sku\":\""
        + escape(sku)
        + "\",\"quantity\":"
        + quantity
        + ",\"customerId\":\""
        + escape(customerId)
        + "\",\"status\":\""
        + escape(status)
        + "\"}";
  }

  private static String escape(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}
