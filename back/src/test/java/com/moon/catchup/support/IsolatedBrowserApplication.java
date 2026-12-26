package com.moon.catchup.support;

import com.moon.catchup.CatchupApplication;
import com.moon.verification.BrowserGenerationEventController;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.Ordered;

/**
 * 브라우저 검증 런처에만 HTTP 포트와 임시 토큰을 전달한다.
 * <p>프록시는 요청을 보내기 전 같은 TCP 연결에서 일회성 챌린지로 서버를 확인한다.
 * 제어 소켓이 끊기면 새 요청을 차단하고 검증 앱을 종료한다.
 */
public final class IsolatedBrowserApplication implements Filter, Ordered, ApplicationListener<ApplicationReadyEvent> {
    private final byte[] token = HexFormat.of().formatHex(new SecureRandom().generateSeed(32))
            .getBytes(StandardCharsets.US_ASCII);
    private final Path socket;
    private volatile boolean ready;

    private IsolatedBrowserApplication(Path socket) {
        this.socket = socket;
    }

    /** 임의 실행 옵션 또는 소유자가 다른 제어 소켓은 Spring 시작 전에 거부한다. */
    public static void main(String[] args) throws IOException {
        String path = System.getenv("CATCHUP_TEST_SOCKET");
        if (args.length != 0 || !"bootTestRun".equals(System.getProperty("catchup.test.launcher")) || path == null) {
            throw new IllegalStateException("Use the browser verification launcher");
        }
        Path socket = Path.of(path);
        Path directory = socket.getParent();
        Path home = Path.of(System.getProperty("user.home"));
        if (!socket.isAbsolute() || directory == null || Files.isSymbolicLink(directory)
                || Files.isSymbolicLink(socket) || !Files.getOwner(directory).equals(Files.getOwner(home))
                || !Files.getOwner(socket).equals(Files.getOwner(home))
                || !Files.getPosixFilePermissions(directory).equals(PosixFilePermissions.fromString("rwx------"))
                || ((int) Files.getAttribute(socket, "unix:mode", LinkOption.NOFOLLOW_LINKS) & 0170000) != 0140000) {
            throw new IllegalStateException("Invalid browser launcher socket");
        }
        IsolatedBrowserApplication gate = new IsolatedBrowserApplication(socket);
        SpringApplication application = new SpringApplication(CatchupApplication.class);
        application.addInitializers(context -> {
            GenericApplicationContext registry = (GenericApplicationContext) context;
            registry.registerBean("browserVerificationGate", IsolatedBrowserApplication.class, () -> gate);
            registry.registerBean(BrowserGenerationEventController.class);
        });
        application.run();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    /** 검증 DB와 웹 서버 준비가 끝난 뒤에만 비공개 채널로 접속 정보를 전달한다. */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        ServletWebServerApplicationContext context = (ServletWebServerApplicationContext) event.getApplicationContext();
        int port = context.getWebServer().getPort();
        if (port < 49152 || port > 65535 || !"127.0.0.1".equals(context.getEnvironment().getProperty("server.address"))) {
            throw new IllegalStateException("Invalid browser verification endpoint");
        }
        IsolatedPostgresDriver.verifyDatabase();
        try {
            SocketChannel channel = SocketChannel.open(StandardProtocolFamily.UNIX);
            channel.connect(UnixDomainSocketAddress.of(this.socket));
            ByteBuffer message = StandardCharsets.US_ASCII.encode("{\"port\":" + port + ",\"token\":\""
                    + new String(this.token, StandardCharsets.US_ASCII) + "\"}\n");
            this.ready = true;
            while (message.hasRemaining()) {
                channel.write(message);
            }
            Thread.ofPlatform().daemon().name("test-browser-control").start(() -> {
                try (channel) {
                    channel.read(ByteBuffer.allocate(1));
                } catch (IOException ignored) {
                    // 정상 종료와 채널 오류 모두 검증 앱을 종료한다.
                } finally {
                    this.ready = false;
                    context.close();
                }
            });
        } catch (IOException failure) {
            this.ready = false;
            throw new IllegalStateException("Browser verification channel unavailable", failure);
        }
    }

    /** 서버 증명 요청 외에는 토큰을 검증하고 실제 계정 연결 요청을 차단한다. */
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest http = (HttpServletRequest) request;
        HttpServletResponse result = (HttpServletResponse) response;
        if (!this.ready || !"127.0.0.1".equals(http.getRemoteAddr())) {
            result.setStatus(403);
            return;
        }
        if ("GET".equals(http.getMethod()) && "/__catchup_test_identity".equals(http.getRequestURI())) {
            String challenge = http.getHeader("X-Catchup-Test-Challenge");
            if (challenge == null || !challenge.matches("[0-9a-f]{64}")) {
                result.setStatus(400);
                return;
            }
            result.setHeader("X-Catchup-Test-Proof", proof(challenge));
            result.setHeader("Cache-Control", "no-store");
            result.setStatus(204);
            return;
        }
        String supplied = http.getHeader("X-Catchup-Test-Token");
        if (supplied == null || !MessageDigest.isEqual(this.token, supplied.getBytes(StandardCharsets.US_ASCII))
                || http.getServletPath().startsWith("/api/auth/social/")
                || (http.getServletPath().startsWith("/api/ai/connection") && !"GET".equals(http.getMethod()))) {
            result.setStatus(403);
            return;
        }
        chain.doFilter(request, response);
    }

    private String proof(String challenge) throws ServletException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(this.token, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(challenge.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException failure) {
            throw new ServletException("Browser identity proof unavailable", failure);
        }
    }
}
