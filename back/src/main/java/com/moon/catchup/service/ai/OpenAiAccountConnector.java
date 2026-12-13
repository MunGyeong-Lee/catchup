package com.moon.catchup.service.ai;

import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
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
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI 계정 연결의 인가 요청, 신원 검증, 토큰 교환·갱신·폐기을 담당한다.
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
    private final URI discoveryUri;

    protected OpenAiAccountConnector() {
        this(URI.create(ISSUER + "/api/accounts/oauth/token"), URI.create(ISSUER + "/.well-known/jwks.json"),
                URI.create(ISSUER + "/.well-known/openid-configuration"));
    }

    protected OpenAiAccountConnector(URI tokenUri, URI jwksUri, URI discoveryUri) {
        this.tokenUri = tokenUri;
        this.jwksUri = jwksUri;
        this.discoveryUri = discoveryUri;
        this.httpClient = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
    }

    /**
     * 설치 식별자와 일회성 값을 첫 등록 또는 재로그인 요청에 포함한다.
     *
     * @param clientId 재로그인에 사용할 발급 클라이언트 ID 또는 첫 등록 시 null
     * @param hostId 설치 식별자
     * @param redirectUri 이 요청의 루프백 콜백 URI
     * @param state 콜백 검증 값
     * @param nonce ID 토큰 검증 값
     * @param challenge PKCE S256 챌린지
     * @return 시스템 브라우저에서 열 인가 URI
     */
    protected URI authorizationUri(String clientId, String hostId, URI redirectUri, String state, String nonce,
            String challenge) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(ISSUER + "/api/accounts/authorize")
                .queryParam("client_id", "{clientId}");
        if (clientId == null) {
            builder.queryParam("agent_name_hint", "Catchup");
        }
        return builder.queryParam("ext_agent_host_id", "{hostId}")
                .queryParam("response_type", "code")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("resource", "{resource}")
                .queryParam("scope", "{scope}")
                .queryParam("state", "{state}")
                .queryParam("nonce", "{nonce}")
                .queryParam("code_challenge_method", "S256")
                .queryParam("code_challenge", "{challenge}")
                .encode()
                .buildAndExpand(clientId == null ? "dynamic_agent_client" : clientId, hostId, redirectUri, RESOURCE, SCOPES, state, nonce, challenge)
                .toUri();
    }

    /**
     * 발급된 클라이언트 ID로 인가 코드를 한 번 교환하고 토큰과 신원을 검증한다.
     *
     * @param connectionId 로컬 등록 식별자
     * @param localUserId 등록을 시작한 로컬 사용자
     * @param clientId 발급된 클라이언트 식별자
     * @param code 일회성 인가 코드
     * @param verifier 인가 요청의 PKCE 검증자
     * @param redirectUri 인가 요청에서 사용한 루프백 콜백 URI
     * @param nonce 인가 요청에서 사용한 ID 토큰 검증 값
     * @return 검증된 신원과 제공자가 실제 부여한 자격
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     * @throws IllegalStateException 교환이나 신원 검증에 실패한 경우
     */
    protected AiConnectionCredentialsVo exchange(UUID connectionId, UUID localUserId, String clientId, String code,
            String verifier, URI redirectUri, String nonce) throws InterruptedException {
        try {
            HttpRequest tokenRequest = formRequest(this.tokenUri, Map.of(
                    "grant_type", "authorization_code", "client_id", clientId, "code", code,
                    "code_verifier", verifier, "redirect_uri", redirectUri.toString(), "resource", RESOURCE));
            JsonNode response = this.jsonMapper.readTree(this.send(tokenRequest));
            Instant receivedAt = Instant.now();
            String idToken = readToken(response, "id_token");
            if (idToken == null) {
                throw new IllegalStateException("ChatGPT did not return an ID token.");
            }

            String subject = this.verifyIdentity(idToken, clientId, nonce);
            return readCredentials(response, AiAccountIdentityVo.of(connectionId, localUserId, ISSUER, subject, clientId),
                    idToken, Set.of(), false, receivedAt);
        } catch (IOException | ParseException e) {
            throw new IllegalStateException("ChatGPT sign-in could not reach or read the provider.");
        } catch (JacksonException e) {
            throw new IllegalStateException("ChatGPT returned an unreadable token response.");
        }
    }

    /**
     * 저장한 등록의 갱신 토큰을 사용해 새로운 자격을 받는다.
     *
     * @param current 갱신 토큰이 있는 활성 등록
     * @return 회전한 자격 또는 제공자가 갱신 토큰을 영구 거부한 경우 null
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     * @throws IllegalStateException 기존 자격을 유지해야 하는 갱신 실패
     */
    protected AiConnectionCredentialsVo refresh(AiConnectionCredentialsVo current) throws InterruptedException {
        AiAccountIdentityVo identity = current.getIdentity();
        try {
            HttpRequest request = formRequest(this.tokenUri, Map.of(
                    "grant_type", "refresh_token", "client_id", identity.getClientId(),
                    "refresh_token", current.getRefreshToken(), "resource", RESOURCE));
            HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            Instant receivedAt = Instant.now();
            if (response.statusCode() >= 500 || response.statusCode() == 429) {
                throw new IllegalStateException("ChatGPT token refresh is temporarily unavailable.");
            }
            JsonNode payload = this.jsonMapper.readTree(response.body());
            if (response.statusCode() != 200) {
                String error = payload.path("error").asString("");
                if (response.statusCode() >= 400 && response.statusCode() < 500) {
                    switch (error) {
                        case "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
                                "refresh_token_invalidated", "refresh_token_reused":
                            return null;
                        case "invalid_client":
                            throw new IllegalStateException("ChatGPT rejected the registered OAuth client.");
                        default:
                            break;
                    }
                }
                throw new IllegalStateException("ChatGPT token refresh could not be completed.");
            }

            String idToken = readToken(payload, "id_token");
            if (idToken == null) {
                idToken = current.getIdToken();
            } else if (!identity.getSubject().equals(this.verifyIdentity(idToken, identity.getClientId(), null))) {
                throw new IllegalStateException("ChatGPT refresh returned a different account.");
            }
            return readCredentials(payload, identity, idToken, current.getScopes(), true, receivedAt);
        } catch (IOException | ParseException | JacksonException e) {
            throw new IllegalStateException("ChatGPT token refresh could not reach or read the provider.");
        }
    }

    /**
     * OIDC 메타데이터가 지정한 폐기 경로에 갱신 토큰을 보내고 성공 여부를 확인한다.
     *
     * @param credentials 폐기할 갱신 토큰이 있는 등록
     * @return 제공자가 HTTP 200으로 폐기를 확인했는지 여부
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    protected boolean revoke(AiConnectionCredentialsVo credentials) throws InterruptedException {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                HttpRequest discoveryRequest = HttpRequest.newBuilder(this.discoveryUri).timeout(REQUEST_TIMEOUT).GET().build();
                HttpResponse<String> metadata = this.httpClient.send(discoveryRequest, HttpResponse.BodyHandlers.ofString());
                if (metadata.statusCode() == 200) {
                    JsonNode json = this.jsonMapper.readTree(metadata.body());
                    URI endpoint = URI.create(json.path("revocation_endpoint").asString(""));
                    if (!ISSUER.equals(json.path("issuer").asString())
                            || !this.discoveryUri.getScheme().equals(endpoint.getScheme())
                            || !this.discoveryUri.getRawAuthority().equals(endpoint.getRawAuthority())
                            || endpoint.getFragment() != null) {
                        return false;
                    }
                    HttpRequest request = formRequest(endpoint, Map.of("token", credentials.getRefreshToken(),
                            "token_type_hint", "refresh_token", "client_id", credentials.getIdentity().getClientId()));
                    int status = this.httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
                    if (status < 500 && status != 429) {
                        return status == 200;
                    }
                } else if (metadata.statusCode() < 500 && metadata.statusCode() != 429) {
                    return false;
                }
            } catch (IOException e) {
                // 네트워크 오류는 아래 간격으로 재시도한다.
            } catch (JacksonException | IllegalArgumentException e) {
                return false;
            }
            if (attempt < 2) {
                TimeUnit.MILLISECONDS.sleep(100L << attempt);
            }
        }
        return false;
    }

    private static HttpRequest formRequest(URI uri, Map<String, String> parameters) {
        String body = parameters.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static AiConnectionCredentialsVo readCredentials(JsonNode response, AiAccountIdentityVo identity,
            String idToken, Set<String> previousScopes, boolean refresh, Instant receivedAt) {
        String accessToken = readToken(response, "access_token");
        String refreshToken = readToken(response, "refresh_token");
        JsonNode expiresIn = response.path("expires_in");
        JsonNode scope = response.path("scope");
        if (accessToken == null || (refresh && refreshToken == null)
                || !expiresIn.isIntegralNumber() || !expiresIn.canConvertToLong() || expiresIn.asLong() <= 0
                || (!scope.isMissingNode() && !scope.isString())
                || !"Bearer".equalsIgnoreCase(response.path("token_type").asString())) {
            throw new IllegalStateException("ChatGPT returned incomplete credentials.");
        }
        Set<String> scopes = scope.isMissingNode() ? previousScopes
                : Arrays.stream(scope.asString().split(" ")).filter(value -> !value.isEmpty()).collect(Collectors.toSet());
        try {
            return AiConnectionCredentialsVo.of(identity, accessToken, refreshToken, idToken,
                    receivedAt.plusSeconds(expiresIn.asLong()), scopes);
        } catch (DateTimeException | ArithmeticException e) {
            throw new IllegalStateException("ChatGPT returned an invalid token expiry.");
        }
    }

    private static String readToken(JsonNode response, String field) {
        JsonNode token = response.path(field);
        if (token.isMissingNode() || token.isNull()) {
            return null;
        }
        if (!token.isString() || token.asString().isBlank()) {
            throw new IllegalStateException("ChatGPT returned an invalid token field.");
        }
        return token.asString();
    }

    protected void handleCallback(HttpExchange request, String state, String expectedClientId,
            CompletableFuture<Map<String, String>> callback)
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
            String clientId = parameters.getOrDefault("client_id", expectedClientId == null ? "" : expectedClientId);
            String failure = null;
            if (error != null) {
                failure = "access_denied".equals(error) ? "ChatGPT sign-in was canceled." : "ChatGPT authorization failed.";
            } else if (code.isBlank() || "dynamic_agent_client".equals(clientId) || !clientId.matches("[A-Za-z0-9_-]{1,200}")) {
                failure = "ChatGPT registration callback was incomplete.";
            }
            if (failure == null && expectedClientId != null && !expectedClientId.equals(clientId)) {
                failure = "ChatGPT returned a different registered client.";
            }
            try {
                if (failure == null) {
                    parameters.put("client_id", clientId);
                    respond(request, 200, "Authorization received. Return to Catchup to check the result.");
                } else {
                    respond(request, 400, "ChatGPT sign-in ended. Return to Catchup.");
                }
            } finally {
                // HttpServer의 기본 실행기는 요청을 한 스레드에서 처리한다.
                if (failure == null) {
                    callback.complete(parameters);
                } else {
                    callback.completeExceptionally("access_denied".equals(error)
                            ? new AiSignInCanceledException() : new IllegalStateException(failure));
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
     * @param clientId 검증할 대상 클라이언트 ID
     * @param nonce 인가 시도의 검증 값 또는 갱신인 경우 null
     * @return 검증된 계정 식별자
     * @throws IllegalStateException 서명 또는 클레임 검증에 실패한 경우
     * @throws IOException 제공자에 연결할 수 없는 경우
     * @throws ParseException 공개 키를 읽을 수 없는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    private String verifyIdentity(String token, String clientId, String nonce)
            throws IOException, ParseException, InterruptedException {
        HttpRequest jwksRequest = HttpRequest.newBuilder(this.jwksUri).timeout(REQUEST_TIMEOUT).GET().build();
        JWKSet keys = JWKSet.parse(this.send(jwksRequest));
        try {
            DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, new ImmutableJWKSet<>(keys)));
            processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                    new JWTClaimsSet.Builder().issuer(ISSUER).build(),
                    Set.of("aud", "sub", "exp", "iat")));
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
                    || (nonce != null && !nonce.equals(claims.getStringClaim("nonce")))) {
                throw new IllegalStateException("ChatGPT identity could not be verified.");
            }
            return claims.getSubject();
        } catch (ParseException | BadJOSEException | JOSEException | RuntimeException e) {
            throw new IllegalStateException("ChatGPT identity could not be verified.");
        }
    }
}
