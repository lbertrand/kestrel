package io.kestrel.example.aot;

import io.kestrel.FilterChain;
import io.kestrel.KestrelFilter;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;
import io.kestrel.aot.annotations.Filter;

/** Path-scoped AOT filter applied only to {@code /inspect} routes. */
@Filter(path = "/inspect", order = 10)
public class InspectHeaderFilter implements KestrelFilter {

  @Override
  public void filter(KestrelRequest request, KestrelResponse response, FilterChain chain) {
    response.header("X-Inspect-Filter", "active");
    chain.next();
  }
}
