package io.kestrel.helidon;

import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.helidon.http.Status;
import io.helidon.http.media.MediaContext;
import io.helidon.webserver.http.ServerResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HelidonKestrelResponseTest {

  @Mock private ServerResponse helidonResponse;

  @Mock private MediaContext mediaContext;

  private HelidonKestrelResponse kestrelResponse;

  @BeforeEach
  void setUp() {
    kestrelResponse = new HelidonKestrelResponse(helidonResponse, mediaContext);
  }

  @Test
  void testStatus() {
    kestrelResponse.status(200);
    verify(helidonResponse, times(1)).status(200);
  }

  @Test
  void testHeader() {
    kestrelResponse.header("name", "value");
    verify(helidonResponse, times(1)).header("name", "value");
  }

  @Test
  void testSend() {
    kestrelResponse.send("body");
    verify(helidonResponse, times(1)).send("body");
  }

  @Test
  void testSendObject() {
    var body = new Object();
    kestrelResponse.send(body);
    verify(helidonResponse, times(1)).send(body);
  }

  @Test
  void testOk() {
    when(helidonResponse.status(Status.OK_200)).thenReturn(helidonResponse);
    kestrelResponse.ok();
    verify(helidonResponse, times(1)).status(Status.OK_200);
    verify(helidonResponse, times(1)).send();
  }

  @Test
  void testOk_withBody() {
    when(helidonResponse.status(Status.OK_200)).thenReturn(helidonResponse);
    kestrelResponse.ok("body");
    verify(helidonResponse, times(1)).status(Status.OK_200);
    verify(helidonResponse, times(1)).send("body");
  }

  @Test
  void testOk_withObject() {
    var body = new Object();
    kestrelResponse.ok(body);
    verify(helidonResponse, times(1)).status(200);
    verify(helidonResponse, times(1)).send(body);
  }

  @Test
  void testCreated() {
    when(helidonResponse.status(Status.CREATED_201)).thenReturn(helidonResponse);
    when(helidonResponse.header(anyString(), anyString())).thenReturn(helidonResponse);
    kestrelResponse.created("/loc");
    verify(helidonResponse).status(Status.CREATED_201);
    verify(helidonResponse).header("Location", "/loc");
  }

  @Test
  void testCreatedWithBody() {
    var body = new Object();
    kestrelResponse.created(body);
    verify(helidonResponse).status(201);
    verify(helidonResponse).send(body);
  }

  @Test
  void testCreatedWithBodyAndLocation() {
    var body = new Object();
    when(helidonResponse.header(anyString(), anyString())).thenReturn(helidonResponse);
    kestrelResponse.created(body, "/loc");
    verify(helidonResponse).header("Location", "/loc");
    verify(helidonResponse).status(201);
    verify(helidonResponse).send(body);
  }

  @Test
  void testNoContent() {
    when(helidonResponse.status(Status.NO_CONTENT_204)).thenReturn(helidonResponse);
    kestrelResponse.noContent();
    verify(helidonResponse).status(Status.NO_CONTENT_204);
  }

  @Test
  void testNotFound() {
    when(helidonResponse.status(Status.NOT_FOUND_404)).thenReturn(helidonResponse);
    kestrelResponse.notFound();
    verify(helidonResponse).status(Status.NOT_FOUND_404);
  }

  @Test
  void testNotFoundWithBody() {
    when(helidonResponse.status(Status.NOT_FOUND_404)).thenReturn(helidonResponse);
    kestrelResponse.notFound("none");
    verify(helidonResponse).send("none");
  }

  @Test
  void testBadRequestWithBody() {
    when(helidonResponse.status(Status.BAD_REQUEST_400)).thenReturn(helidonResponse);
    kestrelResponse.badRequest("error");
    verify(helidonResponse).send("error");
  }

  @Test
  void testOtherShortcuts() {
    kestrelResponse.badRequest(new Object());
    verify(helidonResponse).status(400);

    kestrelResponse.notFound(new Object());
    verify(helidonResponse).status(404);
  }
}
