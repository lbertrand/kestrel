package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = {ApiRoutes.class})
class ApiRoutesSliceTest {

  private static final JsonCodec<Product> PRODUCT_CODEC = JsonCodec.of(Product.class);

  @MockBean
  ProductStore mockStore =
      new ProductStore() {
        @Override
        public List<Product> findAll() {
          return List.of(new Product(777L, "Stubbed Item", 42.0));
        }

        @Override
        public Optional<Product> findById(long id) {
          return id == 777L
              ? Optional.of(new Product(777L, "Stubbed Item", 42.0))
              : Optional.empty();
        }

        @Override
        public Product create(String name, double price) {
          return new Product(778L, name, price);
        }

        @Override
        public long nextId() {
          return 779L;
        }

        @Override
        public void save(Product product) {}

        @Override
        public Optional<Product> update(long id, String name, double price) {
          return Optional.empty();
        }

        @Override
        public boolean delete(long id) {
          return false;
        }

        @Override
        public int count() {
          return 1;
        }

        @Override
        public void clear() {}
      };

  @Test
  void loadsOnlySelectedControllerAndUsesMockBean(KestrelClient client) {
    client
        .get("/products/777")
        .exchange()
        .expectStatus(200)
        .expectBody(PRODUCT_CODEC)
        .satisfies(p -> assertThat(p.name()).isEqualTo("Stubbed Item"));

    // HelloRoutes is excluded by @KestrelAotTest(controllers = {ApiRoutes.class})
    client.get("/hello").exchange().expectStatus(404);
  }
}
