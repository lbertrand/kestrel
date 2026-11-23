package io.kestrel.aot.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestInstance;

@KestrelAotTest(controllers = {Object.class})
class KestrelAotTestExtensionTest {

  interface GreetingService {
    String greet();
  }

  @MockBean GreetingService stubService = () -> "stubbed";

  @MockBean GreetingService mockitoService;

  @Test
  void resolvesMockBeanFieldsAndFiltersControllers(KestrelClient client, TestInfo testInfo) {
    assertThat(testInfo.getTestMethod()).isPresent();
    assertThat(stubService.greet()).isEqualTo("stubbed");
    assertThat(mockitoService).isNotNull();
    client.get("/unknown").exchange().expectStatus(404);
  }

  @Test
  void testApplicationCreateAppFiltersAndOverrides() {
    KestrelApplication app = () -> Kestrel.create().build();
    assertThat(app.createApp(Set.of(), Map.of())).isNotNull();
  }

  @Nested
  @KestrelAotTest
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  class PerClassStaticMockTest {

    @MockBean static GreetingService staticStub = () -> "per-class";

    @MockBean GreetingService instanceStub = () -> "instance-in-per-class";

    @Test
    void supportsPerClassAndStaticMocks(KestrelClient client) {
      assertThat(staticStub.greet()).isEqualTo("per-class");
      assertThat(instanceStub.greet()).isEqualTo("instance-in-per-class");
      client.get("/dummy").exchange().expectStatus(200).expectBody().isEqualTo("dummy");
    }
  }
}
