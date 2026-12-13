package com.acme.orders.order;

import java.util.List;

import io.kestrel.aot.mapping.Mapper;

@Mapper
public interface OrderMapper {

  OrderResponse toResponse(OrderRow row);

  List<OrderResponse> toResponses(List<OrderRow> rows);
}
