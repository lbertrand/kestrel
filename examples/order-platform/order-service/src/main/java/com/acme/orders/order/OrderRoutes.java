package com.acme.orders.order;

import java.util.List;

import io.kestrel.Response;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.idempotency.Idempotent;
import io.kestrel.aot.security.Authenticated;
import io.kestrel.aot.security.RolesAllowed;
import io.kestrel.aot.validation.Valid;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.jdbc.Database;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.outbox.Outbox;
import io.kestrel.security.SecurityContext;

@Path("/orders")
public class OrderRoutes {

  private static final JsonCodec<OrderCreatedEvent> EVENT_CODEC =
      JsonCodec.of(OrderCreatedEvent.class);

  private final OrderRepository repository;
  private final OrderMapper mapper;
  private final InventoryClient inventoryClient;
  private final Database database;
  private final Outbox outbox;

  public OrderRoutes(
      OrderRepository repository,
      OrderMapper mapper,
      InventoryClient inventoryClient,
      Database database,
      Outbox outbox) {
    this.repository = repository;
    this.mapper = mapper;
    this.inventoryClient = inventoryClient;
    this.database = database;
    this.outbox = outbox;
  }

  @Post
  @RolesAllowed("CUSTOMER")
  @Idempotent(ttl = "PT10M", required = true)
  @Json
  public Response<OrderResponse> create(@Valid @Body CreateOrderRequest request) {
    String customerId = SecurityContext.require().subject();
    inventoryClient.reserve(request.sku(), new ReserveStockDto(request.quantity()));

    OrderResponse created =
        database.inTransaction(
            () -> {
              long id =
                  repository.insertOrder(
                      request.sku(), request.quantity(), customerId, "CONFIRMED");
              OrderCreatedEvent event =
                  new OrderCreatedEvent(
                      id, request.sku(), request.quantity(), customerId, "CONFIRMED");
              outbox.appendJson("order.created", "Order", String.valueOf(id), event, EVENT_CODEC);
              return new OrderResponse(
                  id, request.sku(), request.quantity(), customerId, "CONFIRMED");
            });
    return Response.status(201).body(created);
  }

  @Get
  @Authenticated
  @Json
  public List<OrderResponse> list() {
    return mapper.toResponses(repository.listAll());
  }

  @Get("/{id}")
  @Authenticated
  @Json
  public OrderResponse getById(@PathParam("id") long id) {
    return repository
        .findOrder(id)
        .map(mapper::toResponse)
        .orElseThrow(() -> new EntityNotFoundException("Order", id));
  }
}
