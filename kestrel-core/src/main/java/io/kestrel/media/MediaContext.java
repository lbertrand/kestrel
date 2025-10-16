package io.kestrel.media;

import java.util.ServiceLoader;

public interface MediaContext {
  static MediaContext create() {
    // todo: load from config
    return create(Thread.currentThread().getContextClassLoader());
  }

  static MediaContext create(ClassLoader classLoader) {
    return new DefaultMediaContext(ServiceLoader.load(MediaSupport.class, classLoader));
  }
}
