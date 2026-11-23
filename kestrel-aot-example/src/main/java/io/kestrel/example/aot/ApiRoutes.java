package io.kestrel.example.aot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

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

/** Defines the routes for the AOT example application using annotations. */
@Path("/products")
public class ApiRoutes {

  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

  // In-memory "database" for products
  private static final Map<Long, Product> PRODUCTS_DB = new ConcurrentHashMap<>();
  private static final AtomicLong ID_GENERATOR = new AtomicLong();

  static {
    // Initialize 10000 products to stress serialization
    for (long i = 1; i <= 10000; i++) {
      PRODUCTS_DB.put(i, new Product(i, "Product " + i, 10.0 + i));
    }
    ID_GENERATOR.set(10000);
  }

  /** Clears and re-initializes the in-memory product database for test isolation. */
  public static void clearProducts() {
    PRODUCTS_DB.clear();
    ID_GENERATOR.set(0); // Reset ID generator for consistent testing
  }

  @Get
  @Json
  public List<Product> getAllProducts() {
    return new ArrayList<>(PRODUCTS_DB.values());
  }

  @Get("/{id}")
  @Json
  public Optional<Product> getProductById(@PathParam("id") long id) {
    return Optional.ofNullable(PRODUCTS_DB.get(id));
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
    Product newProduct =
        new Product(ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
    PRODUCTS_DB.put(newProduct.id(), newProduct);
    return newProduct;
  }

  @Post("/validated")
  @Json
  public Product createValidated(@Valid @Body ValidatedProductRequest request) {
    Product newProduct =
        new Product(ID_GENERATOR.incrementAndGet(), request.name(), request.price());
    PRODUCTS_DB.put(newProduct.id(), newProduct);
    return newProduct;
  }

  @Get("/validated/{id}")
  @Json
  public Optional<Product> getValidatedById(@PathParam("id") @Positive long id) {
    return Optional.ofNullable(PRODUCTS_DB.get(id));
  }

  @Get("/trace")
  public String currentTraceId() {
    return TraceContext.currentTraceId();
  }

  @Post("/accepted")
  @Json
  public Response<Product> createAccepted(@Body CreateProductRequest productRequest) {
    Product newProduct =
        new Product(ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
    PRODUCTS_DB.put(newProduct.id(), newProduct);
    return Response.status(202).header("X-Job-ID", "job-" + newProduct.id()).body(newProduct);
  }

  @Get("/response/{id}")
  @Json
  public Response<Product> getProductResponse(@PathParam("id") long id) {
    Product product = PRODUCTS_DB.get(id);
    if (product == null) {
      return Response.notFound();
    }
    return Response.ok(product).header("X-Source", "aot");
  }

  @Get("/empty-response")
  public Response<Void> emptyResponse() {
    return Response.status(202).header("X-Empty", "true").build();
  }

  @Post("/legacy") // New endpoint for legacy product
  @Json
  public LegacyProduct createLegacyProduct(@Body CreateLegacyProductRequest productRequest) {
    LegacyProduct newLegacyProduct =
        new LegacyProduct(
            ID_GENERATOR.incrementAndGet(), productRequest.getName(), productRequest.getPrice());
    // Convert to Product for storage in PRODUCTS_DB
    PRODUCTS_DB.put(
        newLegacyProduct.getId(),
        new Product(
            newLegacyProduct.getId(), newLegacyProduct.getName(), newLegacyProduct.getPrice()));
    return newLegacyProduct;
  }

  @Put("/{id}")
  @Json
  public Optional<Product> updateProduct(@PathParam("id") long id, @Body Product product) {
    if (!PRODUCTS_DB.containsKey(id)) {
      return Optional.empty();
    }
    Product updatedProduct = new Product(id, product.name(), product.price());
    PRODUCTS_DB.put(id, updatedProduct);
    return Optional.of(updatedProduct);
  }

  @Delete("/{id}")
  public void deleteProduct(@PathParam("id") long id, KestrelResponse res) {
    if (PRODUCTS_DB.remove(id) != null) {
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
