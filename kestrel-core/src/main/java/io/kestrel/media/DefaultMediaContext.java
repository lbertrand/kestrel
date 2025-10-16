package io.kestrel.media;

import java.util.List;
import java.util.ServiceLoader;

class DefaultMediaContext implements MediaContext {
  private final List<MediaSupport> supports;

  DefaultMediaContext(ServiceLoader<MediaSupport> loaded) {
    this.supports = loaded.stream().map(ServiceLoader.Provider::get).toList();
  }
}
