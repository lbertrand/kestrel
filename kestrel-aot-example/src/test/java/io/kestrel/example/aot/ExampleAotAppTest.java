package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.aot.testing.AotAppProvider;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@KestrelTest(provider = AotAppProvider.class)
class ExampleAotAppTest {

  @BeforeEach
  void clearState() {
    ApiRoutes.clearProducts();
  }

  @Test
  void getHello(KestrelClient client) {
    client
        .get("/hello")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello, World!");
  }

  @Test
  void getHelloName(KestrelClient client) {
    client
        .get("/hello/Tester")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello, Tester!");
  }

  @Test
  void getHelloNested(KestrelClient client) {
    client
        .get("/hello/nested")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello from a nested route!");
  }

  @Test
  void getConfigTest(KestrelClient client) {
    client
        .get("/config-test")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello from application.properties!");
  }

  @Test
  void getQueryWithParam(KestrelClient client) {
    client
        .get("/query?name=Tester")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello, Tester!");
  }

  @Test
  void getQueryWithoutParam(KestrelClient client) {
    client
        .get("/query")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Hello, stranger!");
  }

  @Test
  void getGroupedApiStatus(KestrelClient client) {
    client
        .get("/grouped-api/status")
        .exchange()
        .expectStatus(200)
        .expectBody(String.class)
        .isEqualTo("Grouped API Status: OK");
  }

  // --- Product API Tests ---

  @Test
  void postProduct(KestrelClient client) {
    // Create a new product
    String jsonBody = "{\"name\":\"Test Product\",\"price\":19.99}";
    client
        .post("/products")
        .body(jsonBody)
        .exchange()
        .expectStatus(201) // Created
        .expectHeader("Content-Type", "application/json")
        .expectBody(Product.class)
        .satisfies(
            product -> {
              assertThat(product.id()).isNotNull();
              assertThat(product.name()).isEqualTo("Test Product");
              assertThat(product.price()).isEqualTo(19.99);
            });
  }

  @Test
  void getProductsEmpty(KestrelClient client) {
    // Initially, no products should be there (test run isolation)
    client
        .get("/products")
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBodyList(Product.class)
        .hasSize(0);
  }

  @Test
  void getProductsAfterPost(KestrelClient client) {
    // 1. Create one product and get it
    String createJson = "{\"name\":\"Laptop\",\"price\":1200.00}";
    var createResponse = client.post("/products").body(createJson).exchange();
    createResponse.expectStatus(201);
    Product createdProduct = createResponse.<Product>expectBody(Product.class).get();

    // 2. Get all products
    var getAllResponse = client.get("/products").exchange();
    getAllResponse.expectStatus(200);
    getAllResponse.expectHeader("Content-Type", "application/json");

    // 3. Verify the list of products
    var listAssertion = getAllResponse.expectBodyList(Product.class);
    listAssertion.hasSize(1);
    listAssertion.containsExactly(createdProduct);
  }

  @Test
  void getProductById(KestrelClient client) {
    // Create a product first
    String createJson = "{\"name\":\"Mouse\",\"price\":25.50}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(Product.class)
            .get();

    // Get by ID
    client
        .get("/products/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectBody(Product.class)
        .isEqualTo(createdProduct);
  }

  @Test
  void getProductByIdNotFound(KestrelClient client) {
    client
        .get("/products/9999") // Non-existent ID
        .exchange()
        .expectStatus(404); // Not Found
  }

  @Test
  void putProduct(KestrelClient client) {
    // Create a product
    String createJson = "{\"name\":\"Keyboard\",\"price\":75.00}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(Product.class)
            .get();

    // Update the product
    String updateJson = "{\"name\":\"Mechanical Keyboard\",\"price\":80.00}";
    Product updatedProduct =
        client
            .put("/products/" + createdProduct.id())
            .body(updateJson)
            .exchange()
            .expectStatus(200) // OK
            .expectHeader("Content-Type", "application/json")
            .expectBody(Product.class)
            .satisfies(
                product -> {
                  assertThat(product.id()).isEqualTo(createdProduct.id());
                  assertThat(product.name()).isEqualTo("Mechanical Keyboard");
                  assertThat(product.price()).isEqualTo(80.00);
                })
            .get();

    // Verify the update
    client
        .get("/products/" + createdProduct.id())
        .exchange()
        .expectStatus(200)
        .expectBody(Product.class)
        .isEqualTo(updatedProduct);
  }

  @Test
  void putProductNotFound(KestrelClient client) {
    String updateJson = "{\"name\":\"Non Existent\",\"price\":1.0}";
    client
        .put("/products/9999") // Non-existent ID
        .body(updateJson)
        .exchange()
        .expectStatus(404); // Not Found
  }

  @Test
  void deleteProduct(KestrelClient client) {
    // Create a product
    String createJson = "{\"name\":\"Monitor\",\"price\":300.00}";
    Product createdProduct =
        client
            .post("/products")
            .body(createJson)
            .exchange()
            .expectStatus(201)
            .expectBody(Product.class)
            .get();

    // Delete the product
    client.delete("/products/" + createdProduct.id()).exchange().expectStatus(204); // No Content

    // Verify it's deleted
    client.get("/products/" + createdProduct.id()).exchange().expectStatus(404); // Not Found
  }

  @Test
  void deleteProductNotFound(KestrelClient client) {
    client
        .delete("/products/9999") // Non-existent ID
        .exchange()
        .expectStatus(404) // Not Found
        .expectBody(ErrorResponse.class)
        .satisfies(error -> assertThat(error.message()).isEqualTo("Product not found"));
  }
}
