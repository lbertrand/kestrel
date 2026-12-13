package io.kestrel.aot.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.api.BeanWiringContext;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.CodeBlock;

/**
 * The central orchestrator for the Kestrel Ahead-Of-Time (AOT) build process.
 *
 * <p>This processor discovers modular extensions via {@link ServiceLoader} and coordinates their
 * analysis and generation phases. It ensures that metadata is collected during the processing
 * rounds and that code generation occurs once analysis is complete.
 */
@AutoService(Processor.class)
public class KestrelAotProcessor extends AbstractProcessor {

  static final String VERBOSE_OPTION = "kestrel.aot.verbose";

  private final List<KestrelAotExtension> extensions = new ArrayList<>();
  private final Set<String> supportedAnnotations = new HashSet<>();
  private final Set<String> supportedOptions = new HashSet<>();

  /** Initializes the processor and discovers all available extensions on the classpath. */
  @Override
  public synchronized void init(ProcessingEnvironment processingEnv) {
    super.init(processingEnv);
    supportedOptions.add(VERBOSE_OPTION);
    boolean verbose = isVerbose(processingEnv);

    // Load extensions using the Service Provider Interface (SPI)
    ServiceLoader.load(KestrelAotExtension.class, getClass().getClassLoader())
        .forEach(
            ext -> {
              ext.init(processingEnv);
              extensions.add(ext);
              supportedAnnotations.addAll(ext.getSupportedAnnotationTypes());
              supportedOptions.addAll(ext.getSupportedOptions());
              if (verbose) {
                processingEnv
                    .getMessager()
                    .printMessage(
                        Diagnostic.Kind.NOTE,
                        "Kestrel AOT: Loaded extension [" + ext.getClass().getSimpleName() + "]");
              }
            });
    extensions.sort(
        Comparator.comparingInt(KestrelAotExtension::order)
            .thenComparing(ext -> ext.getClass().getName()));
  }

  static boolean isVerbose(ProcessingEnvironment processingEnv) {
    return "true".equalsIgnoreCase(processingEnv.getOptions().get(VERBOSE_OPTION));
  }

  @Override
  public Set<String> getSupportedOptions() {
    return Set.copyOf(supportedOptions);
  }

  /**
   * Main processing loop.
   *
   * <p>1. Routes annotated elements to the appropriate extensions for analysis. 2. Triggers the
   * final generation phase once the compiler signals processing is over.
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    if (!roundEnv.processingOver()) {
      for (KestrelAotExtension ext : extensions) {
        ext.analyze(roundEnv);
      }
      for (KestrelAotExtension ext : extensions) {
        try {
          ext.generateInitial();
        } catch (IOException e) {
          processingEnv
              .getMessager()
              .printMessage(
                  Diagnostic.Kind.ERROR,
                  "Kestrel AOT: Initial generation failed: " + e.getMessage());
        }
      }
      return false;
    }

    if (isVerbose(processingEnv)) {
      processingEnv
          .getMessager()
          .printMessage(Diagnostic.Kind.NOTE, "Kestrel AOT: Processing Over reached");
    }
    runFinalGeneration(roundEnv.errorRaised());
    return false;
  }

  private void runFinalGeneration(boolean errorRaised) {
    CoreAotExtension coreExtension = findCoreAndGenerateOthers();
    if (errorRaised || anyExtensionHasErrors()) {
      return;
    }
    BeanWiringExtension wiringExtension = findWiringExtension();
    BeanWiringPlan plan = buildWiringPlan(wiringExtension);
    if (coreExtension == null || plan.hasErrors()) {
      return;
    }

    List<CodeBlock> prodContributions = collectContributions(coreExtension, plan.context(false));
    List<CodeBlock> testContributions = collectContributions(coreExtension, plan.context(true));
    try {
      coreExtension.generateApplication(plan, prodContributions, testContributions);
    } catch (IOException e) {
      processingEnv
          .getMessager()
          .printMessage(Diagnostic.Kind.ERROR, "Kestrel AOT: Generation failed: " + e.getMessage());
    }
  }

  private boolean anyExtensionHasErrors() {
    for (KestrelAotExtension ext : extensions) {
      if (ext.hasErrors()) {
        return true;
      }
    }
    return false;
  }

  private @org.jspecify.annotations.Nullable CoreAotExtension findCoreAndGenerateOthers() {
    CoreAotExtension coreExtension = null;
    for (KestrelAotExtension ext : extensions) {
      if (ext instanceof CoreAotExtension core) {
        coreExtension = core;
      } else if (!ext.hasErrors()) {
        generateExtension(ext);
      }
    }
    return coreExtension;
  }

  private @org.jspecify.annotations.Nullable BeanWiringExtension findWiringExtension() {
    for (KestrelAotExtension ext : extensions) {
      if (ext instanceof BeanWiringExtension wiring) {
        return wiring;
      }
    }
    return null;
  }

  private BeanWiringPlan buildWiringPlan(
      @org.jspecify.annotations.Nullable BeanWiringExtension wiringExtension) {
    Set<TypeElement> requiredBeans = new LinkedHashSet<>();
    CodeBlock configExpr = null;
    for (KestrelAotExtension ext : extensions) {
      requiredBeans.addAll(ext.requiredBeans());
      CodeBlock extConfig = ext.configExpression();
      if (extConfig != null) {
        configExpr = extConfig;
      }
    }
    boolean hasWiringDefs =
        wiringExtension != null
            && (wiringExtension.hasDefinitions() || wiringExtension.hasErrors());
    if (!hasWiringDefs && requiredBeans.isEmpty() && configExpr == null) {
      return BeanWiringPlan.empty();
    }
    return new BeanGraphPlanner(processingEnv).plan(wiringExtension, requiredBeans, configExpr);
  }

  private List<CodeBlock> collectContributions(
      CoreAotExtension coreExtension, BeanWiringContext wiring) {
    List<CodeBlock> contributions = new ArrayList<>();
    for (KestrelAotExtension ext : extensions) {
      if (!java.util.Objects.equals(ext, coreExtension)) {
        contributions.addAll(ext.contributeToApplication("builder", wiring));
      }
    }
    return contributions;
  }

  private void generateExtension(KestrelAotExtension ext) {
    try {
      ext.generate();
    } catch (IOException e) {
      processingEnv
          .getMessager()
          .printMessage(Diagnostic.Kind.ERROR, "Kestrel AOT: Generation failed: " + e.getMessage());
    }
  }

  /** Returns the aggregate of all annotation types supported by the loaded extensions. */
  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return supportedAnnotations.isEmpty() ? Set.of("*") : supportedAnnotations;
  }

  /** Targets the latest supported version of the Java language. */
  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }
}
