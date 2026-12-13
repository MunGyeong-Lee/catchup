package com.moon.catchup.service.chatgpt;

import com.moon.catchup.domain.chatgpt.ChatGptIdentityVo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import org.springframework.stereotype.Service;

/**
 * 로컬 사용자의 새 ChatGPT 등록을 시작하고 해당 시도의 루프백 콜백을 처리한다.
 *
 * <p>콜백은 관리 API와 독립적으로 IPv4 루프백에서만 수신한다. 인증을 시작한
 * 호출자가 시스템 브라우저를 열고 같은 호출에서 검증된 신원을 받는다.
 * 토큰은 교환과 신원 검증에 사용한 뒤 폐기한다.
 * 설치 식별자는 운영체제 사용자 설정에 저장해 백엔드 재시작 후에도 재사용한다.
 */
@Service
public class ChatGptOAuthService {
    private static final String LOOPBACK_HOST = "127.0.0.1";
    private static final String CALLBACK_PATH = "/auth/callback";
    private static final String HOST_ID_KEY = "ext_agent_host_id";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ChatGptOAuthProvider provider;
    private final Preferences hostPreferences;
    private final Duration callbackTimeout;

    /** 로컬 설치 설정과 OpenAI 프로덕션 제공자를 사용하는 인증 서비스를 구성한다. */
    public ChatGptOAuthService() {
        this(new ChatGptOAuthProvider(), Preferences.userRoot().node("com/moon/catchup/chatgpt"), Duration.ofMinutes(5));
    }

    protected ChatGptOAuthService(ChatGptOAuthProvider provider, Preferences hostPreferences, Duration callbackTimeout) {
        this.provider = provider;
        this.hostPreferences = hostPreferences;
        this.callbackTimeout = callbackTimeout;
    }

    /**
     * 시도마다 별도의 리스너를 열고 브라우저 인증 결과를 기다린다.
     *
     * <p>호출자는 신뢰할 수 있는 현재 사용자 ID를 전달하고, 브라우저 실행 콜백은
     * 사용자 입력을 기다리지 않고 반환해야 한다. 루프백의 GET /auth/callback은
     * state가 일치하는 첫 콜백만 소비한다. 콜백 본문에는 고정된 안내 문구를 반환한다.
     * 취소, 시간 초과, 교환 실패 시 리스너를 닫으며 재시도는 새로운 시도로 시작한다.
     *
     * @param localUserId 로컬에서 인증된 현재 사용자 식별자
     * @param openBrowser 시스템 브라우저에서 인가 URI를 여는 호출자
     * @return 이 시도의 로컬 사용자에게 귀속된 검증 신원
     * @throws IllegalStateException 사용자가 취소하거나 인증을 완료할 수 없는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public ChatGptIdentityVo signIn(UUID localUserId, Consumer<URI> openBrowser) throws InterruptedException {
        Objects.requireNonNull(localUserId, "A local user is required.");
        Objects.requireNonNull(openBrowser, "A browser launcher is required.");
        String hostId = this.getHostId();
        String state = randomValue();
        String nonce = randomValue();
        String verifier = randomValue();
        CompletableFuture<Map<String, String>> callback = new CompletableFuture<>();

        HttpServer listener;
        try {
            listener = HttpServer.create(new InetSocketAddress(LOOPBACK_HOST, 0), 8);
        } catch (IOException e) {
            throw new IllegalStateException("ChatGPT loopback listener could not start.");
        }

        try {
            listener.createContext(CALLBACK_PATH, request -> handleCallback(request, state, callback));
            listener.start();
            URI redirectUri = URI.create("http://" + LOOPBACK_HOST + ":" + listener.getAddress().getPort() + CALLBACK_PATH);
            URI authorizationUri = this.provider.authorizationUri(hostId, redirectUri, state, nonce, challenge(verifier));
            try {
                openBrowser.accept(authorizationUri);
            } catch (RuntimeException e) {
                throw new IllegalStateException("The ChatGPT sign-in browser could not open.");
            }

            Map<String, String> parameters = callback.get(this.callbackTimeout.toMillis(), TimeUnit.MILLISECONDS);
            String subject = this.provider.exchange(parameters.get("client_id"), parameters.get("code"),
                    verifier, redirectUri, nonce);
            return ChatGptIdentityVo.of(localUserId, ChatGptOAuthProvider.ISSUER, subject, parameters.get("client_id"));
        } catch (TimeoutException e) {
            throw new IllegalStateException("ChatGPT sign-in expired.");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause().getMessage());
        } finally {
            listener.stop(0);
        }
    }

    private static void handleCallback(HttpExchange request, String state, CompletableFuture<Map<String, String>> callback)
            throws IOException {
        try (request) {
            if (!CALLBACK_PATH.equals(request.getRequestURI().getRawPath())
                    || !(LOOPBACK_HOST + ":" + request.getLocalAddress().getPort())
                            .equals(request.getRequestHeaders().getFirst("Host"))) {
                respond(request, 404, "Unknown sign-in callback.");
                return;
            }
            if (!"GET".equals(request.getRequestMethod())) {
                respond(request, 405, "Unsupported callback method.");
                return;
            }

            Map<String, String> parameters;
            try {
                parameters = decodeQuery(request.getRequestURI().getRawQuery());
            } catch (IllegalArgumentException e) {
                respond(request, 400, "Invalid sign-in callback.");
                return;
            }
            String returnedState = parameters.getOrDefault("state", "");
            if (!MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), returnedState.getBytes(StandardCharsets.UTF_8))) {
                respond(request, 400, "Invalid sign-in state.");
                return;
            }
            if (callback.isDone()) {
                respond(request, 409, "This sign-in callback was already used.");
                return;
            }

            String error = parameters.get("error");
            String code = parameters.getOrDefault("code", "");
            String clientId = parameters.getOrDefault("client_id", "");
            String failure = null;
            if (error != null) {
                failure = "access_denied".equals(error) ? "ChatGPT sign-in was canceled." : "ChatGPT authorization failed.";
            } else if (code.isBlank() || "dynamic_agent_client".equals(clientId) || !clientId.matches("[A-Za-z0-9_-]{1,200}")) {
                failure = "ChatGPT registration callback was incomplete.";
            }
            try {
                if (failure == null) {
                    respond(request, 200, "Authorization received. Return to Catchup to check the result.");
                } else {
                    respond(request, 400, "ChatGPT sign-in ended. Return to Catchup.");
                }
            } finally {
                // HttpServer의 기본 실행기는 요청을 한 스레드에서 처리한다.
                if (failure == null) {
                    callback.complete(parameters);
                } else {
                    callback.completeExceptionally(new IllegalStateException(failure));
                }
            }
        }
    }

    private static void respond(HttpExchange request, int status, String message) throws IOException {
        request.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        request.getResponseHeaders().set("Cache-Control", "no-store");
        request.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        request.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'");
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        request.sendResponseHeaders(status, body.length);
        try (OutputStream responseBody = request.getResponseBody()) {
            responseBody.write(body);
        }
    }

    private static Map<String, String> decodeQuery(String query) {
        if (query == null || query.length() > 8192) {
            throw new IllegalArgumentException("Invalid callback query.");
        }
        Map<String, String> parameters = new HashMap<>();
        for (String parameter : query.split("&")) {
            String[] pair = parameter.split("=", 2);
            if (pair.length != 2 || parameters.putIfAbsent(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(pair[1], StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("Invalid callback parameter.");
            }
        }
        return parameters;
    }

    private String getHostId() {
        synchronized (ChatGptOAuthService.class) {
            try {
                this.hostPreferences.sync();
                String hostId = this.hostPreferences.get(HOST_ID_KEY, null);
                if (hostId == null) {
                    hostId = "urn:uuid:" + UUID.randomUUID();
                    this.hostPreferences.put(HOST_ID_KEY, hostId);
                    this.hostPreferences.flush();
                }
                return hostId;
            } catch (BackingStoreException e) {
                throw new IllegalStateException("ChatGPT installation ID could not be saved.");
            }
        }
    }

    private static String randomValue() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("PKCE SHA-256 is unavailable.");
        }
    }
}
