package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class PaginationTest {

  @Test
  void clampsPageRequestAndParsesFromQuery() {
    PageRequest clamped = PageRequest.of(10, 500, 100);
    assertThat(clamped.offset()).isEqualTo(10);
    assertThat(clamped.limit()).isEqualTo(100);
    assertThat(clamped.maxLimit()).isEqualTo(100);

    PageRequest basic = PageRequest.of(0, 25);
    assertThat(basic.limit()).isEqualTo(25);
    assertThat(basic.maxLimit()).isEqualTo(25);

    var emptyReq = new TestKestrelFakes.FakeRequest();
    PageRequest defaults = PageRequest.fromQuery(emptyReq, 20, 100);
    assertThat(defaults.offset()).isZero();
    assertThat(defaults.limit()).isEqualTo(20);

    var customReq =
        new TestKestrelFakes.FakeRequest()
            .withQueryParam("offset", "40")
            .withQueryParam("limit", "999");
    PageRequest parsed = PageRequest.fromQuery(customReq, 20, 50);
    assertThat(parsed.offset()).isEqualTo(40);
    assertThat(parsed.limit()).isEqualTo(50);

    var badOffset = new TestKestrelFakes.FakeRequest().withQueryParam("offset", "abc");
    assertThatThrownBy(() -> PageRequest.fromQuery(badOffset, 20, 50))
        .isInstanceOf(IllegalArgumentException.class);
    var negOffset = new TestKestrelFakes.FakeRequest().withQueryParam("offset", "-1");
    assertThatThrownBy(() -> PageRequest.fromQuery(negOffset, 20, 50))
        .isInstanceOf(IllegalArgumentException.class);
    var zeroLimit = new TestKestrelFakes.FakeRequest().withQueryParam("limit", "0");
    assertThatThrownBy(() -> PageRequest.fromQuery(zeroLimit, 20, 50))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> PageRequest.of(0, 10, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PageRequest.fromQuery(emptyReq, 0, 10))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PageRequest.fromQuery(emptyReq, 10, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void buildsPageAndCursorPage() {
    PageRequest req = PageRequest.of(0, 2, 10);
    Page<String> p1 = Page.of(List.of("a", "b"), 5L, req);
    assertThat(p1.items()).containsExactly("a", "b");
    assertThat(p1.total()).isEqualTo(5L);
    assertThat(p1.offset()).isZero();
    assertThat(p1.limit()).isEqualTo(2);
    assertThat(p1.hasMore()).isTrue();

    Page<String> last = Page.of(List.of("e"), 5L, PageRequest.of(4, 2, 10));
    assertThat(last.hasMore()).isFalse();

    assertThatThrownBy(() -> new Page<>(List.of(), -1L, 0, 1, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Page<>(List.of(), 0L, -1, 1, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Page<>(List.of(), 0L, 0, 0, false))
        .isInstanceOf(IllegalArgumentException.class);

    CursorPage<String> cp = CursorPage.of(List.of("x", "y"), "cur-2");
    assertThat(cp.hasMore()).isTrue();
    assertThat(cp.nextCursor()).isEqualTo("cur-2");

    CursorPage<String> cpBlank = CursorPage.of(List.of("x"), "  ");
    assertThat(cpBlank.hasMore()).isFalse();
    assertThat(cpBlank.nextCursor()).isNull();

    CursorPage<String> empty = CursorPage.empty();
    assertThat(empty.items()).isEmpty();
    assertThat(empty.hasMore()).isFalse();
    assertThat(empty.nextCursor()).isNull();
  }
}
