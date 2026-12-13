package com.moon.catchup.service.ai;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI 계정 연결의 인가 요청, 루프백 콜백 검증, 코드 교환과 신원 검증을 담당한다.
 *
 * <p>인가, 코드 교환, 공개 키 조회는
 * <a href="https://developers.openai.com/siwc/token-sharing-open-source/sign-in">OpenAI의 로컬 앱 사양</a>과
 * 프로덕션 OIDC 메타데이터에 따른다.
 */
@Component
public final class OpenAiAccountConnector {
    protected static final String LOOPBACK_HOST = "127.0.0.1";
    protected static final String CALLBACK_PATH = "/auth/callback";
    protected static final String ISSUER = "https://auth.openai.com";
    private static final String RESOURCE = "https://api.openai.com/v1";
    private static final String SCOPES = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final URI tokenUri;
    private final URI jwksUri;

    protected OpenAiAccountConnector() {
        this(URI.create(ISSUER + "/api/accounts/oauth/token"), URI.create(ISSUER + "/.well-known/jwks.json"));
    }

    protected OpenAiAccountConnector(URI tokenUri, URI jwksUri) {
        this.tokenUri = tokenUri;
        this.jwksUri = jwksUri;
        this.httpClient = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
    }

    /**
     * 설치 식별자와 일회성 값을 OpenAI의 동적 등록 요청에 포함한다.
     *
     * @param hostId 설치 식별자
     * @param redirectUri 이 요청의 루프백 콜백 URI
     * @param state 콜백 검증 값
     * @param nonce ID 토큰 검증 값
     * @param challenge PKCE S256 챌린지
     * @return 시스템 브라우저에서 열 인가 URI
     */
    protected URI authorizationUri(String hostId, URI redirectUri, String state, String nonce, String challenge) {
        return UriComponentsBuilder.fromUriString(ISSUER + "/api/accounts/authorize")
                .queryParam("client_id", "dynamic_agent_client")
                .queryParam("agent_name_hint", "Catchup")
                .queryParam("ext_agent_host_id", "{hostId}")
                .queryParam("response_type", "code")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("resource", "{resource}")
                .queryParam("scope", "{scope}")
                .queryParam("state", "{state}")
                .queryParam("nonce", "{nonce}")
                .queryParam("code_challenge_method", "S256")
                .queryParam("code_challenge", "{challenge}")
                .encode()
                .buildAndExpand(hostId, redirectUri, RESOURCE, SCOPES, state, nonce, challenge)
                .toUri();
    }

    /**
     * 발급된 클라이언트 ID로 코드를 한 번 교환하고 검증된 토큰의 주체를 반환한다.
     *
     * @param clientId OpenAI가 콜백에 반환한 클라이언트 식별자
     * @param code 일회성 인가 코드
     * @param verifier 인가 요청의 PKCE 검증자
     * @param redirectUri 인가 요청에서 사용한 루프백 콜백 URI
     * @param nonce 인가 요청에서 사용한 ID 토큰 검증 값
     * @return 서명과 클레임을 검증한 계정 식별자
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     * @throws IllegalStateException 교환이나 신원 검증에 실패한 경우
     */
    protected String exchange(String clientId, String code, String verifier, URI redirectUri, String nonce)
            throws InterruptedException {
        try {
            Map<String, String> parameters = Map.of(
                    "grant_type", "authorization_code", "client_id", clientId, "code", code,
                    "code_verifier", verifier, "redirect_uri", redirectUri.toString(), "resource", RESOURCE);
            String body = parameters.entrySet().stream()
                    .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                            + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&"));
            HttpRequest tokenRequest = HttpRequest.newBuilder(this.tokenUri).timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            JsonNode response = this.jsonMapper.readTree(this.send(tokenRequest));
            JsonNode idToken = response.path("id_token");
            if (!idToken.isString() || idToken.asString().isBlank()) {
                throw new IllegalStateException("ChatGPT did not return an ID token.");
            }

            HttpRequest jwksRequest = HttpRequest.newBuilder(this.jwksUri).timeout(REQUEST_TIMEOUT).GET().build();
            JWKSet keys = JWKSet.parse(this.send(jwksRequest));
            return verifyIdentity(idToken.asString(), keys, clientId, nonce);
        } catch (IOException | ParseException e) {
            throw new IllegalStateException("ChatGPT sign-in could not reach or read the provider.");
        } catch (JacksonException e) {
            throw new IllegalStateException("ChatGPT returned an unreadable token response.");
        }
    }

    protected void handleCallback(HttpExchange request, String state, CompletableFuture<Map<String, String>> callback)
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

    private String send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("ChatGPT rejected the sign-in request.");
        }
        return response.body();
    }

    /**
     * RS256 서명과 발급자, 대상, 만료, 발급 시각, nonce, 계정 식별자를 검증한다.
     *
     * @param token 제공자가 반환한 ID 토큰
     * @param keys OpenAI의 공개 키 목록
     * @param clientId 검증할 대상 클라이언트 ID
     * @param nonce 인가 시도의 검증 값
     * @return 검증된 계정 식별자
     * @throws IllegalStateException 서명 또는 클레임 검증에 실패한 경우
     */
    private static String verifyIdentity(String token, JWKSet keys, String clientId, String nonce) {
        try {
            DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, new ImmutableJWKSet<>(keys)));
            processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                    new JWTClaimsSet.Builder().issuer(ISSUER).build(),
                    Set.of("aud", "sub", "exp", "iat", "nonce")));
            JWTClaimsSet claims = processor.process(token, null);
            List<String> audienceList = claims.getAudience();
            String authorizedParty = claims.getStringClaim("azp");
            Instant now = Instant.now();
            if (!audienceList.contains(clientId)
                    || (claims.getClaims().containsKey("azp") && !clientId.equals(authorizedParty))
                    || (audienceList.size() > 1 && !clientId.equals(authorizedParty))
                    || claims.getSubject().isBlank()
                    || !claims.getExpirationTime().toInstant().isAfter(now)
                    || claims.getIssueTime().toInstant().isAfter(now.plusSeconds(5))
                    || !nonce.equals(claims.getStringClaim("nonce"))) {
                throw new IllegalStateException("ChatGPT identity could not be verified.");
            }
            return claims.getSubject();
        } catch (ParseException | BadJOSEException | JOSEException | RuntimeException e) {
            throw new IllegalStateException("ChatGPT identity could not be verified.");
        }
    }
}
