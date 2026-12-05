package io.kestrel.example;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.Config;
import io.kestrel.ConfigRef;
import io.kestrel.FilterChain;
import io.kestrel.HttpMethod;
import io.kestrel.Kestrel;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.ProblemDetailMapper;
import io.kestrel.Response;
import io.kestrel.RouteProvider;
import io.kestrel.Router;
import io.kestrel.cors.Cors;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.httpclient.KestrelHttpClient;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseHealthCheck;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.media.json.JsonTypes;
import io.kestrel.observability.HealthResult;
import io.kestrel.observability.Observability;
import io.kestrel.openapi.OpenApi;
import io.kestrel.openapi.OpenApiDocument;
import io.kestrel.openapi.OpenApiOperation;
import io.kestrel.openapi.OpenApiResponse;
import io.kestrel.openapi.OpenApiSchema;
import io.kestrel.openapi.OpenApiUi;
import io.kestrel.security.JwtAuthenticator;
import io.kestrel.security.Security;
import io.kestrel.staticfiles.StaticFiles;
import io.kestrel.validation.Validation;
import io.kestrel.validation.Validator;

public class ExampleApp {

  public static final JsonCodec<Product> PRODUCT_CODEC = JsonCodec.of(Product.class);
  public static final JsonCodec<List<Product>> PRODUCT_LIST_CODEC = JsonCodec.listOf(Product.class);
  public static final JsonCodec<Map<String, List<Product>>> CATALOG_CODEC =
      JsonCodec.mapOf(JsonTypes.listOf(Product.class));
  public static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);
  public static final JsonCodec<AppInfo> APP_INFO_CODEC = JsonCodec.of(AppInfo.class);
  private static final Validator<Product> PRODUCT_VALIDATOR =
      Validation.of(
          (product, ctx) ->
              ctx.notBlank("name", product.name())
                  .size("name", product.name(), 2, 100)
                  .positive("price", product.price()));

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

  // Simple ErrorResponse POJO for consistent API error messages
  @Json
  public record ErrorResponse(String message) {}

  // Simple Product POJO
  @Json
  public record Product(Long id, String name, double price) {}

  // Typesafe startup-bound configuration DTO
  @Json
  public record AppInfo(
      String name,
      int maxConnections,
      boolean debug,
      long timeoutMillis,
      List<String> tags,
      String region) {
    static AppInfo read(Config config, String prefix) {
      Config info = config.prefixed(prefix);
      return new AppInfo(
          info.getString("name").orElseThrow(),
          info.getInt("max-connections").orElse(16),
          info.getBoolean("debug").orElse(false),
          info.getDuration("timeout").orElse(Duration.ofSeconds(5)).toMillis(),
          info.getList("tags").orElse(List.of()),
          info.getString("region").orElse("default"));
    }
  }

  public static final class ProductNotFoundException extends RuntimeException {
    public ProductNotFoundException(long id) {
      super("Product " + id + " not found");
    }
  }

  private static RouteProvider productRoutes() {
    return router -> {
      router.get("/complex", ExampleApp::handleComplex);
      router.get("/error/{id}", ExampleApp::handleProductError);
      router.get("/problem/invalid", ExampleApp::handleInvalidProblem);
      router.get("/problem/{id}", ExampleApp::handleProductProblem);
      router.get("/lookup/{id}", PRODUCT_CODEC, ExampleApp::handleLookupProduct);
      router.get("/response/{id}", ExampleApp::handleGetProductResponse);
      router.get("/trace", (req, res) -> res.ok(req.traceId()));
      router.get(
          "/", (req, res) -> res.ok(new ArrayList<>(PRODUCTS_DB.values()), PRODUCT_LIST_CODEC));
      router.get("/{id}", ExampleApp::handleGetProduct);
      router.post("/", ExampleApp::handleCreateProduct);
      router.post("/validated", ExampleApp::handleCreateValidatedProduct);
      router.post("/accepted", ExampleApp::handleAcceptedProduct);
      router.put("/{id}", ExampleApp::handleUpdateProduct);
      router.delete("/{id}", ExampleApp::handleDeleteProduct);
    };
  }

  private static Product handleLookupProduct(KestrelRequest req) {
    return req.pathParam("id", Long.class).map(PRODUCTS_DB::get).orElse(null);
  }

  private static Response<Product> handleGetProductResponse(KestrelRequest req) {
    return req.pathParam("id", Long.class)
        .map(PRODUCTS_DB::get)
        .map(product -> Response.ok(product, PRODUCT_CODEC).header("X-Source", "programmatic"))
        .orElseGet(Response::notFound);
  }

  private static Response<Product> handleAcceptedProduct(KestrelRequest req) {
    Product productRequest = req.body(PRODUCT_CODEC);
    Product newProduct =
        new Product(ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
    PRODUCTS_DB.put(newProduct.id(), newProduct);
    return Response.status(202)
        .header("X-Job-ID", "job-" + newProduct.id())
        .body(newProduct, PRODUCT_CODEC);
  }

  private static void handleProductError(KestrelRequest req, KestrelResponse res) {
    long id = req.pathParam("id", Long.class).orElseThrow();
    throw new ProductNotFoundException(id);
  }

  private static void handleInvalidProblem(KestrelRequest req, KestrelResponse res) {
    throw new KestrelConstraintException("name", "must not be blank");
  }

  private static void handleProductProblem(KestrelRequest req, KestrelResponse res) {
    long id = req.pathParam("id", Long.class).orElseThrow();
    throw new EntityNotFoundException("Product", id);
  }

  private static void handleComplex(KestrelRequest req, KestrelResponse res) {
    var electronics = new ArrayList<Product>();
    electronics.add(new Product(101L, "Laptop", 999.99));
    electronics.add(new Product(102L, "Mouse", 25.50));

    var books = new ArrayList<Product>();
    books.add(new Product(201L, "Kestrel Guide", 40.00));

    var catalog = new HashMap<String, List<Product>>();
    catalog.put("electronics", electronics);
    catalog.put("books", books);

    res.ok(catalog, CATALOG_CODEC);
  }

  private static void handleGetProduct(KestrelRequest req, KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id ->
                Optional.ofNullable(PRODUCTS_DB.get(id))
                    .ifPresentOrElse(
                        product -> res.ok(product, PRODUCT_CODEC),
                        () -> res.notFound(new ErrorResponse("Product not found"), ERROR_CODEC)),
            () -> res.badRequest(new ErrorResponse("Invalid product ID"), ERROR_CODEC));
  }

  private static void handleCreateProduct(KestrelRequest req, KestrelResponse res) {
    try {
      Product productRequest = req.body(PRODUCT_CODEC);
      Product newProduct =
          new Product(
              ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
      PRODUCTS_DB.put(newProduct.id(), newProduct);
      res.created(newProduct, PRODUCT_CODEC);
    } catch (Exception e) {
      res.badRequest(new ErrorResponse("Invalid product data: " + e.getMessage()), ERROR_CODEC);
    }
  }

  private static void handleCreateValidatedProduct(KestrelRequest req, KestrelResponse res) {
    Product productRequest = PRODUCT_VALIDATOR.validateOrThrow(req.body(PRODUCT_CODEC));
    Product newProduct =
        new Product(ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
    PRODUCTS_DB.put(newProduct.id(), newProduct);
    res.created(newProduct, PRODUCT_CODEC);
  }

  private static void handleUpdateProduct(KestrelRequest req, KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id -> {
              if (!PRODUCTS_DB.containsKey(id)) {
                res.notFound(new ErrorResponse("Product not found"), ERROR_CODEC);
                return;
              }
              try {
                Product productRequest = req.body(PRODUCT_CODEC);
                Product updatedProduct =
                    new Product(id, productRequest.name(), productRequest.price());
                PRODUCTS_DB.put(id, updatedProduct);
                res.ok(updatedProduct, PRODUCT_CODEC);
              } catch (Exception e) {
                res.badRequest(
                    new ErrorResponse("Invalid product data: " + e.getMessage()), ERROR_CODEC);
              }
            },
            () -> res.badRequest(new ErrorResponse("Invalid product ID"), ERROR_CODEC));
  }

  private static void handleDeleteProduct(KestrelRequest req, KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id -> {
              if (PRODUCTS_DB.remove(id) != null) {
                res.noContent();
              } else {
                res.notFound(new ErrorResponse("Product not found"), ERROR_CODEC);
              }
            },
            () -> res.badRequest(new ErrorResponse("Invalid product ID"), ERROR_CODEC));
  }

  /**
   * Clears the in-memory product database. This is primarily for testing purposes to ensure test
   * isolation.
   */
  public static void clearDatabase() {
    PRODUCTS_DB.clear();
    ID_GENERATOR.set(0); // Reset ID generator for consistent testing
  }

  public static void main(String[] args) {
    app().start();
  }

  private static RouteProvider helloRoutes() {
    return router -> {
      router.get("/", (req, res) -> res.ok("Hello, World!"));
      router.put("/", (req, res) -> res.ok("PUT Hello, World!"));
      router.delete("/", (req, res) -> res.ok("DELETE Hello, World!"));
      router.patch("/", (req, res) -> res.ok("PATCH Hello, World!"));

      // Define dynamic route before static group to test precedence
      router.get(
          "/{name}",
          (req, res) -> {
            String name = req.pathParam("name").orElse("stranger");
            res.ok("Hello, " + name + "!");
          });

      router.group(
          "/nested",
          nestedRouter ->
              nestedRouter.get("/", (req, res) -> res.ok("Hello from a nested route!")));
    };
  }

  private static RouteProvider groupedRoutes() {
    return router -> {
      router.exception(
          ProductNotFoundException.class,
          (ex, req, res) -> res.status(410).send("Scoped: " + ex.getMessage()));
      router.get("/status", (req, res) -> res.ok("Grouped API Status: OK"));
      router.get(
          "/error/{id}",
          (req, res) -> {
            long id = req.pathParam("id", Long.class).orElseThrow();
            throw new ProductNotFoundException(id);
          });
    };
  }

  private static void inspectFilter(KestrelRequest req, KestrelResponse res, FilterChain chain) {
    res.header("X-Inspect-Filter", "active");
    chain.next();
  }

  private static void handleInspect(KestrelRequest req, KestrelResponse res) {
    res.ok(
        req.method()
            + ":"
            + req.path()
            + ":"
            + req.header("X-Client").orElse("unknown")
            + ":"
            + req.cookie("session").orElse("none"));
  }

  public static Kestrel app() {
    Database notesDb = NoteRoutes.createDatabase();
    KestrelHttpClient echoClient = KestrelHttpClient.fromConfig(Config.load(), "services.echo");
    JwtAuthenticator jwtAuth = SecureRoutes.createAuthenticator();
    var builder =
        Kestrel.create()
            .port(8080)
            .addComponent(notesDb)
            .addComponent(echoClient)
            .addComponent(jwtAuth)
            .filter("/inspect", ExampleApp::inspectFilter)
            .filter(Security.filter(jwtAuth))
            .feature(StaticFiles.fromClasspath("static").at("/").and("static").at("/assets"))
            .feature(corsFeature())
            .feature(
                Observability.defaults()
                    .readinessCheck(
                        "catalog", () -> HealthResult.up(Map.of("products", PRODUCTS_DB.size())))
                    .readinessCheck("database", DatabaseHealthCheck.of(notesDb)))
            .exception(
                ProductNotFoundException.class,
                (ex, req, res) -> res.notFound(new ErrorResponse(ex.getMessage()), ERROR_CODEC))
            .exceptionMapper(Security.exceptionMapper())
            .exceptionMapper(ProblemDetailMapper.defaults())
            .routes(openApiRoutes())
            .routes((r, startupConfig) -> configureRoutes(r, startupConfig, notesDb, echoClient));
    ShowcaseRoutes.wire(builder, notesDb);
    return builder.build();
  }

  private static OpenApi openApiRoutes() {
    OpenApiDocument doc =
        OpenApiDocument.builder("Kestrel Example API", "1.0.0")
            .addOperation(
                OpenApiOperation.builder(HttpMethod.GET, "/products")
                    .summary("List all products")
                    .addResponse(
                        new OpenApiResponse(
                            200,
                            "Product list",
                            "application/json",
                            OpenApiSchema.array(OpenApiSchema.ref("Product"))))
                    .build())
            .addSchema(
                "Product",
                OpenApiSchema.object(
                    Map.of(
                        "id",
                        OpenApiSchema.int64(),
                        "name",
                        OpenApiSchema.string(),
                        "price",
                        OpenApiSchema.number()),
                    List.of("id", "name", "price")))
            .build();
    return OpenApi.of(doc).ui(OpenApiUi.SWAGGER_UI);
  }

  private static Cors corsFeature() {
    return Cors.allowOrigins("https://app.example.com")
        .allowMethods(
            HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH)
        .allowHeaders("Content-Type", "Authorization")
        .exposeHeaders("X-Job-ID")
        .allowCredentials(true)
        .maxAge(Duration.ofHours(1));
  }

  private static void configureRoutes(
      Router r, Config startupConfig, Database notesDb, KestrelHttpClient echoClient) {
    AppInfo appInfo = startupConfig.read("app.info", AppInfo::read);
    ConfigRef<AppInfo> liveAppInfo = startupConfig.watch("app.info", AppInfo::read);
    r.get("/config/info", (req, res) -> res.ok(appInfo, APP_INFO_CODEC));
    r.get("/config/live", (req, res) -> res.ok(liveAppInfo.get(), APP_INFO_CODEC));
    r.group("/hello", helloRoutes());
    r.group("/products", productRoutes());
    r.group("/notes", NoteRoutes.routes(notesDb));
    r.group("/secure", SecureRoutes.routes());
    r.group("/grouped-api", groupedRoutes());
    r.get(
        "/config-test",
        (req, res, config) ->
            res.ok(
                "Hello from "
                    + config.getString("app.message").orElse("No message configured")
                    + "!"));
    r.get(
        "/query",
        (req, res) -> res.ok("Hello, " + req.queryParam("name").orElse("stranger") + "!"));
    r.get("/trace", (req, res) -> res.ok(req.traceId()));
    r.get("/inspect", ExampleApp::handleInspect);
    r.get(
        "/inspect/proxy",
        (req, res) ->
            res.ok(
                echoClient
                    .get("/inspect")
                    .header("X-Client", req.header("X-Client").orElse("proxy"))
                    .sendString()));
  }
}
