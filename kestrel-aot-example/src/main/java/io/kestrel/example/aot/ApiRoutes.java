package io.kestrel.example.aot;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.KestrelResponse;
import io.kestrel.Response;
import io.kestrel.TraceContext;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.validation.Positive;
import io.kestrel.aot.validation.Valid;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;

/** Defines the routes for the AOT example application using annotations and wired beans. */
@Path("/products")
public class ApiRoutes {

  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);
  private static final AtomicReference<ProductStore> ACTIVE_STORE = new AtomicReference<>();

  private final ProductStore store;

  /** Constructs {@link ApiRoutes} with a compile-time wired {@link ProductStore}. */
  public ApiRoutes(ProductStore store) {
    this.store = store;
    ACTIVE_STORE.set(store);
  }

  /** Clears the active product store for test isolation. */
  public static void clearProducts() {
    ProductStore current = ACTIVE_STORE.get();
    if (current != null) {
      current.clear();
    }
  }

  @Get
  @Json
  public List<Product> getAllProducts() {
    return store.findAll();
  }

  @Get("/{id}")
  @Json
  public Optional<Product> getProductById(@PathParam("id") long id) {
    return store.findById(id);
  }

  @Get("/error/{id}")
  @Json
  public Product getProductOrThrow(@PathParam("id") long id) {
    throw new ProductNotFoundException(id);
  }

  @Get("/problem/invalid")
  public String invalidProblem() {
    throw new KestrelConstraintException("name", "must not be blank");
  }

  @Get("/problem/{id}")
  public String productProblem(@PathParam("id") long id) {
    throw new EntityNotFoundException("Product", id);
  }

  @Post
  @Json
  public Product createProduct(@Body CreateProductRequest productRequest) {
    return store.create(productRequest.name(), productRequest.price());
  }

  @Post("/validated")
  @Json
  public Product createValidated(@Valid @Body ValidatedProductRequest request) {
    return store.create(request.name(), request.price());
  }

  @Get("/validated/{id}")
  @Json
  public Optional<Product> getValidatedById(@PathParam("id") @Positive long id) {
    return store.findById(id);
  }

  @Get("/trace")
  public String currentTraceId() {
    return TraceContext.currentTraceId();
  }

  @Post("/accepted")
  @Json
  public Response<Product> createAccepted(@Body CreateProductRequest productRequest) {
    Product newProduct = store.create(productRequest.name(), productRequest.price());
    return Response.status(202).header("X-Job-ID", "job-" + newProduct.id()).body(newProduct);
  }

  @Get("/response/{id}")
  @Json
  public Response<Product> getProductResponse(@PathParam("id") long id) {
    Optional<Product> product = store.findById(id);
    if (product.isEmpty()) {
      return Response.notFound();
    }
    return Response.ok(product.get()).header("X-Source", "aot");
  }

  @Get("/empty-response")
  public Response<Void> emptyResponse() {
    return Response.status(202).header("X-Empty", "true").build();
  }

  @Post("/legacy")
  @Json
  public LegacyProduct createLegacyProduct(@Body CreateLegacyProductRequest productRequest) {
    LegacyProduct newLegacyProduct =
        new LegacyProduct(store.nextId(), productRequest.getName(), productRequest.getPrice());
    store.save(
        new Product(
            newLegacyProduct.getId(), newLegacyProduct.getName(), newLegacyProduct.getPrice()));
    return newLegacyProduct;
  }

  @Put("/{id}")
  @Json
  public Optional<Product> updateProduct(@PathParam("id") long id, @Body Product product) {
    return store.update(id, product.name(), product.price());
  }

  @Delete("/{id}")
  public void deleteProduct(@PathParam("id") long id, KestrelResponse res) {
    if (store.delete(id)) {
      res.noContent();
    } else {
      res.notFound(new ErrorResponse("Product not found"), ERROR_CODEC);
    }
  }

  @Post("/batch")
  @Json
  public void processBatch(@Body List<List<Product>> batches) {
    System.out.println("Processing batch of products: " + batches);
  }
}
