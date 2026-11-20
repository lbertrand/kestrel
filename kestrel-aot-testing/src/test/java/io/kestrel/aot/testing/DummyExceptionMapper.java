package io.kestrel.aot.testing;

import io.kestrel.ExceptionMapper;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;

public class DummyExceptionMapper implements ExceptionMapper {
  @Override
  public boolean handle(Throwable throwable, KestrelRequest request, KestrelResponse response) {
    return false;
  }
}
