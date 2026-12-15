package com.moon.catchup.controller.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.service.export.DocumentExportInputReader;
import com.moon.catchup.service.export.DocumentExportRenderer.Packaging;
import com.moon.catchup.service.export.PdfDocumentExportRenderer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 서블릿 연결에서 변환 실패, 포화, 시간 초과와 전송 중단 시 파일 수명을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.document-export.timeout=1s", "catchup.document-export.max-concurrent=1"})
public class DocumentExportIntegrationTest {
    private static final String DOWNLOAD = "/api/documents/1/download?format=PDF";
    private final HttpClient client = HttpClient.newHttpClient();
    private final AtomicReference<Path> outputFile = new AtomicReference<>();
    @LocalServerPort private int port;
    @Autowired private JsonMapper jsonMapper;
    @MockitoBean private DocumentExportInputReader inputReader;
    @MockitoBean private PdfDocumentExportRenderer pdfRenderer;

    @BeforeEach
    public void prepareSnapshot() {
        when(this.inputReader.getInput(1)).thenReturn(DocumentExportInputVo.of("검증", List.of(PageVo.of(null, List.of()))));
    }

    /** 일부 바이트를 쓴 뒤 실패해도 파일 헤더와 본문이 노출되지 않는다. */
    @Test
    public void deletesPartialOutputBeforeReturningJson() throws Exception {
        when(this.pdfRenderer.renderFile(any(), any(), any())).thenAnswer(call -> {
            Path file = call.getArgument(2);
            this.outputFile.set(file);
            Files.writeString(file, "partial");
            throw new IOException("Conversion failed");
        });
        this.assertError(this.download(), 500, "INTERNAL_ERROR");
        assertThat(this.outputFile.get()).doesNotExist();
    }

    /** 인터럽트를 무시하는 변환이 실제로 끝나야 다음 작업을 받고, 늦게 생성된 파일도 삭제한다. */
    @Test
    public void retainsSlotUntilLateRendererFinishes() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CompletableFuture<Void> release = new CompletableFuture<>();
        when(this.pdfRenderer.renderFile(any(), any(), any())).thenAnswer(call -> {
            Path file = call.getArgument(2);
            this.outputFile.set(file);
            started.countDown();
            try {
                release.get(5, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                interrupted.countDown();
                release.get(5, TimeUnit.SECONDS);
            }
            Files.writeString(file, "late");
            return Packaging.SINGLE_FILE;
        }).thenAnswer(call -> {
            Path file = call.getArgument(2);
            Files.writeString(file, "next");
            return Packaging.SINGLE_FILE;
        });
        CompletableFuture<HttpResponse<String>> first = this.client.sendAsync(this.request(), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            this.assertError(this.download(), 503, "DOCUMENT_EXPORT_BUSY");
            this.assertError(first.get(4, TimeUnit.SECONDS), 504, "DOCUMENT_EXPORT_TIMEOUT");
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
            this.assertError(this.download(), 503, "DOCUMENT_EXPORT_BUSY");
            assertThat(this.outputFile.get()).exists();
        } finally {
            release.complete(null);
        }
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(this.outputFile.get()).doesNotExist());
        assertThat(this.download().body()).isEqualTo("next");
    }

    /** 응답이 시작된 후 클라이언트가 TCP 연결을 끊어도 요청 소유 파일을 닫고 삭제한다. */
    @Test
    public void deletesFileOnClientDisconnect() throws Exception {
        when(this.pdfRenderer.renderFile(any(), any(), any())).thenAnswer(call -> {
            Path file = call.getArgument(2);
            this.outputFile.set(file);
            try (RandomAccessFile output = new RandomAccessFile(file.toFile(), "rw")) {
                output.setLength(64L * 1024 * 1024);
            }
            return Packaging.SINGLE_FILE;
        });
        try (Socket socket = new Socket("127.0.0.1", this.port)) {
            socket.setSoTimeout(5000);
            socket.setSoLinger(true, 0);
            socket.getOutputStream().write(("GET " + DOWNLOAD + " HTTP/1.1\r\nHost: localhost\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            byte[] prefix = socket.getInputStream().readNBytes(1024);
            assertThat(new String(prefix, StandardCharsets.US_ASCII)).startsWith("HTTP/1.1 200");
            assertThat(this.outputFile.get()).exists();
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(this.outputFile.get()).doesNotExist());
    }

    private HttpRequest request() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + DOWNLOAD))
                .timeout(Duration.ofSeconds(6)).GET().build();
    }

    private HttpResponse<String> download() throws Exception {
        return this.client.send(this.request(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Disposition")).isEmpty();
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
        JsonNode error = this.jsonMapper.readTree(response.body());
        assertThat(error.path("error").asString()).isEqualTo(code);
        assertThat(error.path("error_message").asString()).isNotBlank();
        assertThat(error.path("response").isNull()).isTrue();
    }
}
