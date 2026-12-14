import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Self-contained Java 25 virtual-thread performance, concurrency, and correctness harness for the
 * 3-service {@code order-platform} example.
 */
public final class OrderPlatformBenchmark {

  private static final Pattern AVAILABLE_PATTERN = Pattern.compile("\"available\"\\s*:\\s*(-?\\d+)");
  private static final Pattern RESPONSE_ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*(\\d+)");
  private static final Pattern ORDER_ID_PATTERN = Pattern.compile("\"orderId\"\\s*:\\s*(\\d+)");

  private final String inventoryUrl;
  private final String orderUrl;
  private final String notificationUrl;
  private final String jwtSecret;
  private final int durationSec;
  private final int concurrency;
  private final int wsClients;
  private final int sseClients;
  private final boolean skipContention;
  private final boolean e2eKafka;

  private final HttpClient http;
  private final String customerJwt;

  public OrderPlatformBenchmark(
      String inventoryUrl,
      String orderUrl,
      String notificationUrl,
      String jwtSecret,
      int durationSec,
      int concurrency,
      int wsClients,
      int sseClients,
      boolean skipContention,
      boolean e2eKafka)
      throws Exception {
    this.inventoryUrl = stripTrailingSlash(inventoryUrl);
    this.orderUrl = stripTrailingSlash(orderUrl);
    this.notificationUrl = stripTrailingSlash(notificationUrl);
    this.jwtSecret = jwtSecret;
    this.durationSec = durationSec;
    this.concurrency = concurrency;
    this.wsClients = wsClients;
    this.sseClients = sseClients;
    this.skipContention = skipContention;
    this.e2eKafka = e2eKafka;
    this.http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();
    this.customerJwt = signHs256("perf-customer", "CUSTOMER", jwtSecret);
  }

  public static void main(String[] args) throws Exception {
    String inventoryUrl = "http://127.0.0.1:8081";
    String orderUrl = "http://127.0.0.1:8082";
    String notificationUrl = "http://127.0.0.1:8083";
    String jwtSecret = "order-platform-dev-jwt-secret-32b!";
    int durationSec = 8;
    int concurrency = 32;
    int wsClients = 50;
    int sseClients = 50;
    boolean skipContention = false;
    boolean e2eKafka = false;

    for (String arg : args) {
      if (arg.startsWith("--inventory-url=")) {
        inventoryUrl = arg.substring("--inventory-url=".length());
      } else if (arg.startsWith("--order-url=")) {
        orderUrl = arg.substring("--order-url=".length());
      } else if (arg.startsWith("--notification-url=")) {
        notificationUrl = arg.substring("--notification-url=".length());
      } else if (arg.startsWith("--jwt-secret=")) {
        jwtSecret = arg.substring("--jwt-secret=".length());
      } else if (arg.startsWith("--duration-sec=")) {
        durationSec = Integer.parseInt(arg.substring("--duration-sec=".length()));
      } else if (arg.startsWith("--concurrency=")) {
        concurrency = Integer.parseInt(arg.substring("--concurrency=".length()));
      } else if (arg.startsWith("--ws-clients=")) {
        wsClients = Integer.parseInt(arg.substring("--ws-clients=".length()));
      } else if (arg.startsWith("--sse-clients=")) {
        sseClients = Integer.parseInt(arg.substring("--sse-clients=".length()));
      } else if ("--skip-contention".equals(arg)) {
        skipContention = true;
      } else if ("--e2e-kafka".equals(arg)) {
        e2eKafka = true;
      } else if ("--help".equals(arg) || "-h".equals(arg)) {
        printUsage();
        return;
      }
    }

    var benchmark =
        new OrderPlatformBenchmark(
            inventoryUrl,
            orderUrl,
            notificationUrl,
            jwtSecret,
            durationSec,
            concurrency,
            wsClients,
            sseClients,
            skipContention,
            e2eKafka);
    benchmark.runAll();
  }

  private void runAll() throws Exception {
    System.out.println("=== Kestrel Order-Platform Performance & Concurrency Benchmark ===");
    System.out.printf(
        "Targets: inventory=%s | order=%s | notification=%s%n",
        inventoryUrl, orderUrl, notificationUrl);
    System.out.printf(
        "Profile: duration=%ds, concurrency=%d, wsClients=%d, sseClients=%d%n%n",
        durationSec, concurrency, wsClients, sseClients);

    waitForReady(inventoryUrl + "/observe/health/ready");
    waitForReady(orderUrl + "/observe/health/ready");
    waitForReady(notificationUrl + "/observe/health/ready");

    List<ScenarioResult> results = new ArrayList<>();
    boolean allPassed = true;

    // 1. Cached read on inventory-service
    results.add(
        runSustained(
            "inventory-cached-read",
            () -> {
              HttpRequest req =
                  HttpRequest.newBuilder(URI.create(inventoryUrl + "/inventory/WIDGET-1"))
                      .GET()
                      .timeout(Duration.ofSeconds(5))
                      .build();
              return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            },
            code -> code == 200));

    // 2. Conditional GET (ETag + gzip) on inventory-service
    HttpResponse<byte[]> initialList =
        http.send(
            HttpRequest.newBuilder(URI.create(inventoryUrl + "/inventory"))
                .header("Accept-Encoding", "gzip")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofByteArray());
    String etag = initialList.headers().firstValue("ETag").orElse("");
    if (initialList.statusCode() != 200 || etag.isEmpty()) {
      throw new IllegalStateException(
          "Expected 200 + ETag from GET /inventory, got status="
              + initialList.statusCode()
              + ", etag='"
              + etag
              + "'");
    }
    results.add(
        runSustained(
            "inventory-list-etag-gzip",
            () -> {
              HttpRequest req =
                  HttpRequest.newBuilder(URI.create(inventoryUrl + "/inventory"))
                      .header("Accept-Encoding", "gzip")
                      .header("If-None-Match", etag)
                      .GET()
                      .timeout(Duration.ofSeconds(5))
                      .build();
              return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            },
            code -> code == 304));

    // 2b. End-to-end distributed Order -> Inventory -> Postgres -> Outbox -> Redpanda -> Notification WS
    if (e2eKafka) {
      ScenarioResult e2e = runE2eKafkaPipeline();
      results.add(e2e);
      allPassed &= e2e.passed();
    }

    // 3. Concurrent oversell contention on GADGET-2 (seeded stock = 25)
    if (!skipContention) {
      ScenarioResult contention = runOversellContention();
      results.add(contention);
      allPassed &= contention.passed();
    }

    // 4. JWT + Idempotency replay on order-service
    String replayKey = "perf-replay-" + UUID.randomUUID();
    String replayPayload = "{\"sku\":\"WIDGET-1\",\"quantity\":1}";
    HttpResponse<String> seedOrder =
        http.send(
            HttpRequest.newBuilder(URI.create(orderUrl + "/orders"))
                .header("Authorization", "Bearer " + customerJwt)
                .header("Idempotency-Key", replayKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(replayPayload))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    if (seedOrder.statusCode() != 201) {
      throw new IllegalStateException(
          "Failed to seed idempotent order: status="
              + seedOrder.statusCode()
              + " body="
              + seedOrder.body());
    }
    results.add(
        runSustained(
            "order-jwt-idempotency-replay",
            () -> {
              HttpRequest req =
                  HttpRequest.newBuilder(URI.create(orderUrl + "/orders"))
                      .header("Authorization", "Bearer " + customerJwt)
                      .header("Idempotency-Key", replayKey)
                      .header("Content-Type", "application/json")
                      .POST(HttpRequest.BodyPublishers.ofString(replayPayload))
                      .timeout(Duration.ofSeconds(5))
                      .build();
              HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
              boolean replayed =
                  res.headers()
                      .firstValue("Idempotency-Replayed")
                      .map("true"::equalsIgnoreCase)
                      .orElse(false);
              return (res.statusCode() == 201 && replayed) ? 201 : 599;
            },
            code -> code == 201));

    // 5. Authenticated order read
    results.add(
        runSustained(
            "order-authenticated-read",
            () -> {
              HttpRequest req =
                  HttpRequest.newBuilder(URI.create(orderUrl + "/orders"))
                      .header("Authorization", "Bearer " + customerJwt)
                      .GET()
                      .timeout(Duration.ofSeconds(5))
                      .build();
              return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            },
            code -> code == 200));

    // 6. Rate-limit burst on inventory-service (@RateLimit 60/min)
    ScenarioResult rateLimit = runRateLimitBurst();
    results.add(rateLimit);
    allPassed &= rateLimit.passed();

    // 7. WebSocket + SSE fan-out streaming on notification-service
    ScenarioResult fanout = runNotificationFanout();
    results.add(fanout);
    allPassed &= fanout.passed();

    for (ScenarioResult result : results) {
      allPassed &= result.passed();
    }

    printResultsTable(results);
    if (!allPassed) {
      System.err.println("\nBENCHMARK ASSERTION FAILED");
      System.exit(1);
    }
    System.out.println("\nAll performance & concurrency invariants PASSED.");
  }

  private ScenarioResult runSustained(
      String name, RequestOp op, java.util.function.IntPredicate isOk) throws Exception {
    // 1s warmup
    runWindow(op, isOk, Math.max(1, Math.min(2, durationSec)), Math.min(8, concurrency));
    // Measured window
    WindowStats stats = runWindow(op, isOk, durationSec, concurrency);
    double rps = stats.total() / (stats.elapsedNanos() / 1_000_000_000.0);
    boolean passed = stats.errors() == 0 && stats.total() > 0;
    return ScenarioResult.fromStats(name, rps, stats, passed, stats.statusSummary());
  }

  private WindowStats runWindow(
      RequestOp op, java.util.function.IntPredicate isOk, int seconds, int threads)
      throws Exception {
    AtomicBoolean running = new AtomicBoolean(true);
    ConcurrentLinkedQueue<long[]> perThreadLatencies = new ConcurrentLinkedQueue<>();
    Map<Integer, AtomicInteger> statuses = new ConcurrentHashMap<>();
    AtomicInteger errors = new AtomicInteger();
    CountDownLatch startGate = new CountDownLatch(1);
    CountDownLatch doneGate = new CountDownLatch(threads);

    try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < threads; i++) {
        exec.submit(
            () -> {
              long[] buf = new long[4096];
              int count = 0;
              try {
                startGate.await();
                while (running.get()) {
                  long t0 = System.nanoTime();
                  int status;
                  try {
                    status = op.execute();
                  } catch (Exception ex) {
                    status = -1;
                  }
                  long dt = System.nanoTime() - t0;
                  if (count == buf.length) {
                    buf = Arrays.copyOf(buf, buf.length * 2);
                  }
                  buf[count++] = dt;
                  statuses.computeIfAbsent(status, ignored -> new AtomicInteger()).incrementAndGet();
                  if (!isOk.test(status)) {
                    errors.incrementAndGet();
                  }
                }
              } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
              } finally {
                perThreadLatencies.add(Arrays.copyOf(buf, count));
                doneGate.countDown();
              }
            });
      }

      long startNs = System.nanoTime();
      startGate.countDown();
      Thread.sleep(Duration.ofSeconds(seconds));
      running.set(false);
      doneGate.await();
      long elapsedNs = System.nanoTime() - startNs;
      return WindowStats.compute(perThreadLatencies, statuses, errors.get(), elapsedNs);
    }
  }

  private ScenarioResult runE2eKafkaPipeline() throws Exception {
    int orders = 5;
    Map<Long, Long> sentNanos = new ConcurrentHashMap<>();
    ConcurrentLinkedQueue<Long> deliveryLatencies = new ConcurrentLinkedQueue<>();
    AtomicInteger received = new AtomicInteger();
    CountDownLatch allArrived = new CountDownLatch(orders);

    URI wsUri = URI.create(toWsUrl(notificationUrl) + "/ws/orders");
    WebSocket ws =
        http.newWebSocketBuilder()
            .buildAsync(
                wsUri,
                new WebSocket.Listener() {
                  private final StringBuilder partial = new StringBuilder();

                  @Override
                  public CompletionStage<?> onText(
                      WebSocket webSocket, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) {
                      String msg = partial.toString();
                      partial.setLength(0);
                      recordDelivery(msg, sentNanos, deliveryLatencies, received, allArrived);
                    }
                    webSocket.request(1);
                    return null;
                  }
                })
            .get(10, TimeUnit.SECONDS);

    long startNs = System.nanoTime();
    int created = 0;
    for (int i = 0; i < orders; i++) {
      long t0 = System.nanoTime();
      HttpResponse<String> res =
          http.send(
              HttpRequest.newBuilder(URI.create(orderUrl + "/orders"))
                  .header("Authorization", "Bearer " + customerJwt)
                  .header("Idempotency-Key", "e2e-kafka-" + i + "-" + UUID.randomUUID())
                  .header("Content-Type", "application/json")
                  .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"WIDGET-1\",\"quantity\":1}"))
                  .timeout(Duration.ofSeconds(10))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() == 201) {
        long orderId = parseIntField(RESPONSE_ID_PATTERN, res.body());
        sentNanos.put(orderId, t0);
        created++;
      }
    }

    boolean ok = created == orders && allArrived.await(15, TimeUnit.SECONDS);
    long elapsedNs = System.nanoTime() - startNs;
    try {
      ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
    } catch (Exception ignored) {
    }

    long[] lats = deliveryLatencies.stream().mapToLong(Long::longValue).toArray();
    WindowStats stats =
        WindowStats.fromFlat(
            lats, Map.of(201, new AtomicInteger(created)), ok ? 0 : 1, elapsedNs);
    double rps = received.get() / (elapsedNs / 1_000_000_000.0);
    String note = "created=" + created + "/" + orders + ", wsDelivered=" + received.get() + "/" + orders;
    return ScenarioResult.fromStats("e2e-order-outbox-kafka-ws", rps, stats, ok, note);
  }

  private ScenarioResult runOversellContention() throws Exception {
    int workers = 50;
    CountDownLatch ready = new CountDownLatch(workers);
    CountDownLatch go = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(workers);
    ConcurrentLinkedQueue<Long> latencies = new ConcurrentLinkedQueue<>();
    Map<Integer, AtomicInteger> statuses = new ConcurrentHashMap<>();

    try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < workers; i++) {
        String idemKey = "oversell-" + i + "-" + UUID.randomUUID();
        exec.submit(
            () -> {
              ready.countDown();
              try {
                go.await();
                long t0 = System.nanoTime();
                HttpRequest req =
                    HttpRequest.newBuilder(URI.create(orderUrl + "/orders"))
                        .header("Authorization", "Bearer " + customerJwt)
                        .header("Idempotency-Key", idemKey)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"GADGET-2\",\"quantity\":1}"))
                        .timeout(Duration.ofSeconds(10))
                        .build();
                int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                latencies.add(System.nanoTime() - t0);
                statuses.computeIfAbsent(status, ignored -> new AtomicInteger()).incrementAndGet();
              } catch (Exception ex) {
                statuses.computeIfAbsent(-1, ignored -> new AtomicInteger()).incrementAndGet();
              } finally {
                done.countDown();
              }
            });
      }
      ready.await();
      long startNs = System.nanoTime();
      go.countDown();
      done.await();
      long elapsedNs = System.nanoTime() - startNs;

      HttpResponse<String> stockRes =
          http.send(
              HttpRequest.newBuilder(URI.create(inventoryUrl + "/inventory/GADGET-2"))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      int remainingAvailable = parseIntField(AVAILABLE_PATTERN, stockRes.body());
      int created201 = statuses.getOrDefault(201, new AtomicInteger()).get();
      boolean noOversell =
          created201 > 0
              && created201 <= 25
              && remainingAvailable >= 0
              && created201 == (25 - remainingAvailable);

      long[] allLat = latencies.stream().mapToLong(Long::longValue).toArray();
      WindowStats stats = WindowStats.fromFlat(allLat, statuses, noOversell ? 0 : 1, elapsedNs);
      double rps = stats.total() / (elapsedNs / 1_000_000_000.0);
      String note =
          "created201=" + created201 + ", remainingAvailable=" + remainingAvailable + " | " + stats.statusSummary();
      return ScenarioResult.fromStats("order-oversell-contention", rps, stats, noOversell, note);
    }
  }

  private ScenarioResult runRateLimitBurst() throws Exception {
    int burst = 80;
    long[] lats = new long[burst];
    Map<Integer, AtomicInteger> statuses = new ConcurrentHashMap<>();
    int serverErrors = 0;

    long startNs = System.nanoTime();
    for (int i = 0; i < burst; i++) {
      long t0 = System.nanoTime();
      HttpRequest req =
          HttpRequest.newBuilder(URI.create(inventoryUrl + "/inventory/BOLT-3/reserve"))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString("{\"quantity\":1}"))
              .timeout(Duration.ofSeconds(5))
              .build();
      int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
      lats[i] = System.nanoTime() - t0;
      statuses.computeIfAbsent(status, ignored -> new AtomicInteger()).incrementAndGet();
      if (status >= 500) {
        serverErrors++;
      }
    }
    long elapsedNs = System.nanoTime() - startNs;
    int throttled429 = statuses.getOrDefault(429, new AtomicInteger()).get();
    boolean passed = throttled429 > 0 && serverErrors == 0;
    WindowStats stats = WindowStats.fromFlat(lats, statuses, serverErrors, elapsedNs);
    double rps = burst / (elapsedNs / 1_000_000_000.0);
    return ScenarioResult.fromStats(
        "inventory-ratelimit-burst",
        rps,
        stats,
        passed,
        "429=" + throttled429 + " | " + stats.statusSummary());
  }

  private ScenarioResult runNotificationFanout() throws Exception {
    int eventCount = 20;
    long baseOrderId = 900_000L;
    Map<Long, Long> sentNanos = new ConcurrentHashMap<>();
    ConcurrentLinkedQueue<Long> deliveryLatencies = new ConcurrentLinkedQueue<>();

    AtomicInteger wsReceived = new AtomicInteger();
    AtomicInteger sseReceived = new AtomicInteger();
    CountDownLatch allExpectedDeliveries =
        new CountDownLatch(eventCount * (wsClients + sseClients));

    // Open WebSocket clients
    List<WebSocket> sockets = Collections.synchronizedList(new ArrayList<>(wsClients));
    URI wsUri = URI.create(toWsUrl(notificationUrl) + "/ws/orders");
    List<CompletableFuture<WebSocket>> wsFutures = new ArrayList<>(wsClients);
    for (int i = 0; i < wsClients; i++) {
      CompletableFuture<WebSocket> f =
          http.newWebSocketBuilder()
              .buildAsync(
                  wsUri,
                  new WebSocket.Listener() {
                    private final StringBuilder partial = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(
                        WebSocket webSocket, CharSequence data, boolean last) {
                      partial.append(data);
                      if (last) {
                        String msg = partial.toString();
                        partial.setLength(0);
                        recordDelivery(msg, sentNanos, deliveryLatencies, wsReceived, allExpectedDeliveries);
                      }
                      webSocket.request(1);
                      return null;
                    }
                  });
      wsFutures.add(f);
    }
    for (CompletableFuture<WebSocket> f : wsFutures) {
      sockets.add(f.get(10, TimeUnit.SECONDS));
    }

    // Open SSE clients
    CountDownLatch sseConnected = new CountDownLatch(sseClients);
    List<CompletableFuture<HttpResponse<Void>>> sseFutures = new ArrayList<>(sseClients);
    AtomicBoolean sseStop = new AtomicBoolean(false);
    for (int i = 0; i < sseClients; i++) {
      HttpRequest sseReq =
          HttpRequest.newBuilder(URI.create(notificationUrl + "/notifications/stream"))
              .header("Accept", "text/event-stream")
              .GET()
              .build();
      CompletableFuture<HttpResponse<Void>> f =
          http.sendAsync(
              sseReq,
              HttpResponse.BodyHandlers.fromLineSubscriber(
                  new java.util.concurrent.Flow.Subscriber<>() {
                    private java.util.concurrent.Flow.Subscription sub;
                    private boolean markedConnected;

                    @Override
                    public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                      this.sub = subscription;
                      subscription.request(Long.MAX_VALUE);
                    }

                    @Override
                    public void onNext(String line) {
                      if (sseStop.get()) {
                        sub.cancel();
                        return;
                      }
                      if (!markedConnected && line.startsWith("event: connected")) {
                        markedConnected = true;
                        sseConnected.countDown();
                      } else if (line.startsWith("data: ")) {
                        String payload = line.substring("data: ".length());
                        recordDelivery(
                            payload, sentNanos, deliveryLatencies, sseReceived, allExpectedDeliveries);
                      }
                    }

                    @Override
                    public void onError(Throwable throwable) {}

                    @Override
                    public void onComplete() {}
                  }));
      sseFutures.add(f);
    }
    if (!sseConnected.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Timed out waiting for SSE clients to connect");
    }

    // Publish events
    long startNs = System.nanoTime();
    for (int i = 0; i < eventCount; i++) {
      long orderId = baseOrderId + i;
      String json =
          "{\"orderId\":"
              + orderId
              + ",\"sku\":\"WIDGET-1\",\"quantity\":1,\"customerId\":\"perf-customer\",\"status\":\"CONFIRMED\"}";
      sentNanos.put(orderId, System.nanoTime());
      HttpResponse<Void> postRes =
          http.send(
              HttpRequest.newBuilder(URI.create(notificationUrl + "/notifications/test"))
                  .header("Content-Type", "application/json")
                  .POST(HttpRequest.BodyPublishers.ofString(json))
                  .timeout(Duration.ofSeconds(5))
                  .build(),
              HttpResponse.BodyHandlers.discarding());
      if (postRes.statusCode() != 202) {
        throw new IllegalStateException("Expected 202 from /notifications/test, got " + postRes.statusCode());
      }
    }

    boolean deliveredAll = allExpectedDeliveries.await(15, TimeUnit.SECONDS);
    long elapsedNs = System.nanoTime() - startNs;

    // Cleanly close WS + SSE clients
    sseStop.set(true);
    for (WebSocket ws : sockets) {
      try {
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
      } catch (Exception ignored) {
      }
    }
    for (CompletableFuture<HttpResponse<Void>> f : sseFutures) {
      f.cancel(true);
    }

    long[] allLat = deliveryLatencies.stream().mapToLong(Long::longValue).toArray();
    Map<Integer, AtomicInteger> statuses = Map.of(202, new AtomicInteger(eventCount));
    int expectedTotal = eventCount * (wsClients + sseClients);
    int actualTotal = wsReceived.get() + sseReceived.get();
    boolean passed = deliveredAll && actualTotal == expectedTotal;
    WindowStats stats = WindowStats.fromFlat(allLat, statuses, passed ? 0 : 1, elapsedNs);
    double msgPerSec = actualTotal / (elapsedNs / 1_000_000_000.0);
    String note =
        "ws="
            + wsReceived.get()
            + "/"
            + (eventCount * wsClients)
            + ", sse="
            + sseReceived.get()
            + "/"
            + (eventCount * sseClients);
    return ScenarioResult.fromStats("notification-fanout-streaming", msgPerSec, stats, passed, note);
  }

  private static void recordDelivery(
      String payload,
      Map<Long, Long> sentNanos,
      ConcurrentLinkedQueue<Long> deliveryLatencies,
      AtomicInteger counter,
      CountDownLatch latch) {
    Matcher m = ORDER_ID_PATTERN.matcher(payload);
    if (!m.find()) {
      return;
    }
    long id = Long.parseLong(m.group(1));
    Long sent = sentNanos.get(id);
    if (sent != null) {
      deliveryLatencies.add(Math.max(0L, System.nanoTime() - sent));
      counter.incrementAndGet();
      latch.countDown();
    }
  }

  private void waitForReady(String url) throws Exception {
    for (int i = 0; i < 60; i++) {
      try {
        HttpResponse<Void> res =
            http.send(
                HttpRequest.newBuilder(URI.create(url)).GET().timeout(Duration.ofSeconds(2)).build(),
                HttpResponse.BodyHandlers.discarding());
        if (res.statusCode() == 200) {
          return;
        }
      } catch (Exception ignored) {
      }
      Thread.sleep(250);
    }
    throw new IllegalStateException("Service did not become ready: " + url);
  }

  private static int parseIntField(Pattern p, String body) {
    Matcher m = p.matcher(body);
    if (!m.find()) {
      throw new IllegalStateException("Pattern " + p + " not found in body: " + body);
    }
    return Integer.parseInt(m.group(1));
  }

  private static String stripTrailingSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  private static String toWsUrl(String httpUrl) {
    if (httpUrl.startsWith("https://")) {
      return "wss://" + httpUrl.substring("https://".length());
    }
    if (httpUrl.startsWith("http://")) {
      return "ws://" + httpUrl.substring("http://".length());
    }
    return httpUrl;
  }

  private static String signHs256(String sub, String role, String secret) throws Exception {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String header =
        enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    long exp = Instant.now().getEpochSecond() + 3600;
    String payloadJson =
        "{\"sub\":\"" + sub + "\",\"roles\":[\"" + role + "\"],\"exp\":" + exp + "}";
    String payload = enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    String signingInput = header + "." + payload;
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String sig = enc.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
    return signingInput + "." + sig;
  }

  private static void printResultsTable(List<ScenarioResult> results) {
    System.out.println(
        "| Scenario | Result | Count | Throughput/s | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) | Notes |");
    System.out.println(
        "|---|---|---:|---:|---:|---:|---:|---:|---|");
    for (ScenarioResult r : results) {
      System.out.printf(
          "| %s | %s | %d | %.1f | %.3f | %.3f | %.3f | %.3f | %s |%n",
          r.name(),
          r.passed() ? "PASS" : "FAIL",
          r.count(),
          r.throughput(),
          r.p50Ms(),
          r.p95Ms(),
          r.p99Ms(),
          r.maxMs(),
          r.notes());
    }
  }

  private static void printUsage() {
    System.out.println(
        "Usage: java OrderPlatformBenchmark.java [--inventory-url=...] [--order-url=...] "
            + "[--notification-url=...] [--duration-sec=8] [--concurrency=32] "
            + "[--ws-clients=50] [--sse-clients=50] [--skip-contention]");
  }

  @FunctionalInterface
  private interface RequestOp {
    int execute() throws Exception;
  }

  private record ScenarioResult(
      String name,
      boolean passed,
      int count,
      double throughput,
      double p50Ms,
      double p95Ms,
      double p99Ms,
      double maxMs,
      String notes) {
    static ScenarioResult fromStats(
        String name, double throughput, WindowStats stats, boolean passed, String notes) {
      return new ScenarioResult(
          name,
          passed,
          stats.total(),
          throughput,
          stats.p50Ms(),
          stats.p95Ms(),
          stats.p99Ms(),
          stats.maxMs(),
          notes);
    }
  }

  private record WindowStats(
      int total,
      int errors,
      long elapsedNanos,
      double p50Ms,
      double p95Ms,
      double p99Ms,
      double maxMs,
      String statusSummary) {

    static WindowStats compute(
        ConcurrentLinkedQueue<long[]> chunks,
        Map<Integer, AtomicInteger> statuses,
        int errors,
        long elapsedNanos) {
      int total = 0;
      for (long[] c : chunks) {
        total += c.length;
      }
      long[] all = new long[total];
      int pos = 0;
      for (long[] c : chunks) {
        System.arraycopy(c, 0, all, pos, c.length);
        pos += c.length;
      }
      return fromFlat(all, statuses, errors, elapsedNanos);
    }

    static WindowStats fromFlat(
        long[] all, Map<Integer, AtomicInteger> statuses, int errors, long elapsedNanos) {
      Arrays.sort(all);
      Map<Integer, Integer> sorted = new TreeMap<>();
      statuses.forEach((k, v) -> sorted.put(k, v.get()));
      return new WindowStats(
          all.length,
          errors,
          elapsedNanos,
          percentileMs(all, 0.50),
          percentileMs(all, 0.95),
          percentileMs(all, 0.99),
          percentileMs(all, 1.00),
          sorted.toString());
    }

    private static double percentileMs(long[] sorted, double p) {
      if (sorted.length == 0) {
        return 0.0;
      }
      int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(p * sorted.length) - 1));
      return sorted[idx] / 1_000_000.0;
    }
  }
}
