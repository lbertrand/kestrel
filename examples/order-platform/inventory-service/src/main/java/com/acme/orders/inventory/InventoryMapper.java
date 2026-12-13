package com.acme.orders.inventory;

import java.util.List;

import io.kestrel.aot.mapping.Mapper;

@Mapper
public interface InventoryMapper {

  InventoryItemResponse toResponse(InventoryItemRow row);

  List<InventoryItemResponse> toResponses(List<InventoryItemRow> rows);
}
