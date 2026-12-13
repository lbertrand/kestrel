package com.acme.orders.inventory;

import java.util.List;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Compress;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Named;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.ratelimit.RateLimit;
import io.kestrel.aot.validation.Valid;
import io.kestrel.cache.Cache;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.json.Json;

@Path("/inventory")
public class InventoryRoutes {

  private final InventoryRepository repository;
  private final InventoryMapper mapper;
  private final Cache<String, InventoryItemResponse> skuCache;

  public InventoryRoutes(
      InventoryRepository repository,
      InventoryMapper mapper,
      @Named("sku-cache") Cache<String, InventoryItemResponse> skuCache) {
    this.repository = repository;
    this.mapper = mapper;
    this.skuCache = skuCache;
  }

  @Get
  @Compress(minBytes = 64)
  @CacheControl(maxAge = "PT30S", etag = true)
  @Json
  public List<InventoryItemResponse> list() {
    return mapper.toResponses(repository.listAll());
  }

  @Get("/{sku}")
  @Json
  public InventoryItemResponse getBySku(@PathParam("sku") String sku) {
    return skuCache.get(
        sku,
        () ->
            repository
                .findBySku(sku)
                .map(mapper::toResponse)
                .orElseThrow(() -> new EntityNotFoundException("InventoryItem", sku)));
  }

  @Post("/{sku}/reserve")
  @RateLimit(requests = 60, per = "PT1M")
  @Json
  public InventoryItemResponse reserve(
      @PathParam("sku") String sku, @Valid @Body ReserveStockRequest request) {
    int updated = repository.reserveStock(sku, request.quantity());
    if (updated == 0) {
      if (repository.findBySku(sku).isEmpty()) {
        throw new EntityNotFoundException("InventoryItem", sku);
      }
      throw new InsufficientStockException(sku, request.quantity());
    }
    skuCache.invalidate(sku);
    InventoryItemResponse fresh =
        repository
            .findBySku(sku)
            .map(mapper::toResponse)
            .orElseThrow(() -> new EntityNotFoundException("InventoryItem", sku));
    skuCache.put(sku, fresh);
    return fresh;
  }
}
