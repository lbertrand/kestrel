package io.kestrel.example;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.Kestrel;
import io.kestrel.RouteProvider;
import io.kestrel.staticfiles.StaticFiles;

public class ExampleApp {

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
  public record ErrorResponse(String message) {}

  // Simple Product POJO
  public record Product(Long id, String name, double price) {}

  private static RouteProvider productRoutes() {
    return router -> {
      router.get("/complex", ExampleApp::handleComplex);
      router.get(
          "/",
          (req, res) -> {
            res.header("Content-Type", "application/json");
            res.ok(new java.util.ArrayList<>(PRODUCTS_DB.values()));
          });
      router.get("/{id}", ExampleApp::handleGetProduct);
      router.post("/", ExampleApp::handleCreateProduct);
      router.put("/{id}", ExampleApp::handleUpdateProduct);
      router.delete("/{id}", ExampleApp::handleDeleteProduct);
    };
  }

  private static void handleComplex(io.kestrel.KestrelRequest req, io.kestrel.KestrelResponse res) {
    var electronics = new java.util.ArrayList<Product>();
    electronics.add(new Product(101L, "Laptop", 999.99));
    electronics.add(new Product(102L, "Mouse", 25.50));

    var books = new java.util.ArrayList<Product>();
    books.add(new Product(201L, "Kestrel Guide", 40.00));

    var catalog = new java.util.HashMap<String, java.util.List<Product>>();
    catalog.put("electronics", electronics);
    catalog.put("books", books);

    res.header("Content-Type", "application/json");
    res.ok(catalog);
  }

  private static void handleGetProduct(
      io.kestrel.KestrelRequest req, io.kestrel.KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id ->
                Optional.ofNullable(PRODUCTS_DB.get(id))
                    .ifPresentOrElse(
                        product -> {
                          res.header("Content-Type", "application/json");
                          res.ok(product);
                        },
                        () -> res.notFound(new ErrorResponse("Product not found"))),
            () -> res.badRequest(new ErrorResponse("Invalid product ID")));
  }

  private static void handleCreateProduct(
      io.kestrel.KestrelRequest req, io.kestrel.KestrelResponse res) {
    try {
      Product productRequest = req.body(Product.class);
      Product newProduct =
          new Product(
              ID_GENERATOR.incrementAndGet(), productRequest.name(), productRequest.price());
      PRODUCTS_DB.put(newProduct.id(), newProduct);
      res.header("Content-Type", "application/json");
      res.created(newProduct);
    } catch (Exception e) {
      res.badRequest(new ErrorResponse("Invalid product data: " + e.getMessage()));
    }
  }

  private static void handleUpdateProduct(
      io.kestrel.KestrelRequest req, io.kestrel.KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id -> {
              if (!PRODUCTS_DB.containsKey(id)) {
                res.notFound(new ErrorResponse("Product not found"));
                return;
              }
              try {
                Product productRequest = req.body(Product.class);
                Product updatedProduct =
                    new Product(id, productRequest.name(), productRequest.price());
                PRODUCTS_DB.put(id, updatedProduct);
                res.header("Content-Type", "application/json");
                res.ok(updatedProduct);
              } catch (Exception e) {
                res.badRequest(new ErrorResponse("Invalid product data: " + e.getMessage()));
              }
            },
            () -> res.badRequest(new ErrorResponse("Invalid product ID")));
  }

  private static void handleDeleteProduct(
      io.kestrel.KestrelRequest req, io.kestrel.KestrelResponse res) {
    req.pathParam("id", Long.class)
        .ifPresentOrElse(
            id -> {
              if (PRODUCTS_DB.remove(id) != null) {
                res.noContent();
              } else {
                res.notFound(new ErrorResponse("Product not found"));
              }
            },
            () -> res.badRequest(new ErrorResponse("Invalid product ID")));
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
    return router -> router.get("/status", (req, res) -> res.ok("Grouped API Status: OK"));
  }

  public static Kestrel app() {
    return Kestrel.create()
        .port(8080)
        .feature(StaticFiles.fromClasspath("static").at("/").and("static").at("/assets"))
        .routes(
            r -> {
              // Group all the "hello" routes under a "/hello" prefix
              r.group("/hello", helloRoutes());

              // Group product routes under a "/products" prefix
              r.group("/products", productRoutes());

              // Grouped API example
              r.group("/grouped-api", groupedRoutes());

              // This route remains at the top level
              r.get(
                  "/config-test",
                  (req, res, config) -> {
                    String message =
                        config.getString("app.message").orElse("No message configured");
                    res.ok("Hello from " + message + "!");
                  });

              r.get(
                  "/query",
                  (req, res) -> {
                    String name = req.queryParam("name").orElse("stranger");
                    res.ok("Hello, " + name + "!");
                  });
            })
        .build();
  }
}
