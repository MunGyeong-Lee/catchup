package com.moon.catchup.service.ai;

import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 로컬 사용자의 AI 계정 연결 시도를 시작하고 검증된 외부 신원을 반환한다.
 *
 * <p>콜백은 관리 API와 독립적으로 IPv4 루프백에서만 수신한다. 인증을 시작한
 * 호출자가 시스템 브라우저를 열고 같은 호출에서 검증된 신원을 받는다.
 * 토큰은 교환과 신원 검증에 사용한 뒤 폐기한다.
 * 설치 식별자는 운영체제 사용자 설정에 저장해 백엔드 재시작 후에도 재사용한다.
 */
@Service
public class AiAccountConnectionService {
    private static final String HOST_ID_KEY = "ext_agent_host_id";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OpenAiAccountConnector openAiAccountConnector;
    private final Preferences hostPreferences;
    private final Duration callbackTimeout;

    /**
     * 계정 연결에 사용할 커넥터와 로컬 설치 설정을 주입받는다.
     *
     * @param openAiAccountConnector OpenAI 계정 연결 커넥터
     * @param preferencesPath 설치 식별자를 보관하는 운영체제 사용자 설정 경로
     * @param callbackTimeout 브라우저 콜백을 기다리는 최대 시간
     */
    public AiAccountConnectionService(
            OpenAiAccountConnector openAiAccountConnector,
            @Value("${catchup.ai.openai.preferences-path:com/moon/catchup/chatgpt}") String preferencesPath,
            @Value("${catchup.ai.openai.callback-timeout:PT5M}") Duration callbackTimeout) {
        this.openAiAccountConnector = openAiAccountConnector;
        this.hostPreferences = Preferences.userRoot().node(preferencesPath);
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
    public AiAccountIdentityVo signIn(UUID localUserId, Consumer<URI> openBrowser) throws InterruptedException {
        Objects.requireNonNull(localUserId, "A local user is required.");
        Objects.requireNonNull(openBrowser, "A browser launcher is required.");
        String hostId = this.getHostId();
        String state = randomValue();
        String nonce = randomValue();
        String verifier = randomValue();
        CompletableFuture<Map<String, String>> callback = new CompletableFuture<>();

        HttpServer listener;
        try {
            listener = HttpServer.create(new InetSocketAddress(OpenAiAccountConnector.LOOPBACK_HOST, 0), 8);
        } catch (IOException e) {
            throw new IllegalStateException("ChatGPT loopback listener could not start.");
        }

        try {
            listener.createContext(OpenAiAccountConnector.CALLBACK_PATH, request -> this.openAiAccountConnector.handleCallback(request, state, callback));
            listener.start();
            URI redirectUri = URI.create("http://" + OpenAiAccountConnector.LOOPBACK_HOST + ":" + listener.getAddress().getPort() + OpenAiAccountConnector.CALLBACK_PATH);
            URI authorizationUri = this.openAiAccountConnector.authorizationUri(hostId, redirectUri, state, nonce, challenge(verifier));
            try {
                openBrowser.accept(authorizationUri);
            } catch (RuntimeException e) {
                throw new IllegalStateException("The ChatGPT sign-in browser could not open.");
            }

            Map<String, String> parameters = callback.get(this.callbackTimeout.toMillis(), TimeUnit.MILLISECONDS);
            String subject = this.openAiAccountConnector.exchange(parameters.get("client_id"), parameters.get("code"),
                    verifier, redirectUri, nonce);
            return AiAccountIdentityVo.of(localUserId, OpenAiAccountConnector.ISSUER, subject, parameters.get("client_id"));
        } catch (TimeoutException e) {
            throw new IllegalStateException("ChatGPT sign-in expired.");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause().getMessage());
        } finally {
            listener.stop(0);
        }
    }

    private String getHostId() {
        synchronized (AiAccountConnectionService.class) {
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
