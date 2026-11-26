package io.kestrel.example.aot;

import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.security.Authenticated;
import io.kestrel.aot.security.Authorize;
import io.kestrel.aot.security.RequiresPermission;
import io.kestrel.aot.security.RolesAllowed;
import io.kestrel.json.Json;
import io.kestrel.security.Principal;

/** AOT-compiled security routes demonstrating JWT, RBAC, permissions, and policy beans. */
@Path("/secure")
@Authenticated
public class SecureRoutes {

  @Get("/me")
  @Json
  public SecureProfile me(Principal principal) {
    return new SecureProfile(principal.subject(), principal.roles(), principal.permissions());
  }

  @Get("/admin")
  @RolesAllowed("ADMIN")
  public String adminOnly(Principal principal) {
    return "admin:" + principal.subject();
  }

  @Get("/orders")
  @RequiresPermission("orders:read")
  public String listOrders() {
    return "orders-ok";
  }

  @Post("/orders")
  @RequiresPermission("orders:write")
  public String createOrder() {
    return "order-created";
  }

  @Get("/owners/{owner}")
  @Authorize(OrderOwnerPolicy.class)
  public String ownerResource(@PathParam("owner") String owner) {
    return "owner:" + owner;
  }
}
