package com.moon.catchup.controller.ai;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 연결 관리와 생성 접수·조회 API의 루프백 접속과 브라우저 출처를 본문 바인딩 전에 검사한다.
 *
 * <p>실제 백엔드 포트와 Vite 프록시가 사용하는 로컬 프론트 포트만 허용한다.
 * 변경 요청에는 같은 Host의 Origin과 커스텀 헤더를 요구해 브라우저 폼과
 * 교차 출처의 단순 요청을 차단한다. 프록시 전달 헤더로 출처를 판정하지 않는다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AiConnectionRequestGuard extends OncePerRequestFilter {
    private static final PathPattern CONNECTION = PathPatternParser.defaultInstance.parse("/api/ai/connection");
    private static final PathPattern REGISTRATION =
            PathPatternParser.defaultInstance.parse("/api/ai/connection/registration");
    private static final PathPattern REAUTHENTICATION =
            PathPatternParser.defaultInstance.parse("/api/ai/connection/reauthentication");
    private static final PathPattern SIGN_IN =
            PathPatternParser.defaultInstance.parse("/api/ai/connection/sign-ins/{signInId}");
    private static final PathPattern GENERATION =
            PathPatternParser.defaultInstance.parse("/api/documents/{documentId}/generation-jobs");
    private static final PathPattern JOB_LIST = PathPatternParser.defaultInstance.parse("/api/generation-jobs");
    private static final PathPattern JOB_EVENTS = PathPatternParser.defaultInstance.parse("/api/generation-jobs/events");
    private static final PathPattern GENERATION_STATUS =
            PathPatternParser.defaultInstance.parse("/api/generation-jobs/{jobId}");
    private static final String REQUEST_HEADER = "X-Catchup-Request";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private final int frontendPort;
    private final HandlerExceptionResolver handlerExceptionResolver;

    /**
     * 허용할 프론트 포트와 MVC 공통 오류 처리기를 설정한다.
     * @param frontendPort Vite에서 사용하는 로컬 포트
     * @param handlerExceptionResolver 필터에서 거부한 요청을 공통 JSON 오류로 변환할 처리기
     */
    public AiConnectionRequestGuard(@Value("${catchup.ai.management.frontend-port}") int frontendPort,
            @Lazy @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
        this.frontendPort = frontendPort;
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    /**
     * MVC와 같은 경로 패턴으로 관리 및 생성 접수·조회 요청만 선별한다.
     * GET에 대응하는 HEAD도 같은 조회 정책을 적용하고 제공자 콜백은 검사하지 않는다.
     * @param request 서블릿 요청
     * @param response 보호 경로에서 캐시를 금지할 응답
     * @param filterChain 검사를 통과하거나 제외된 요청을 전달할 체인
     * @throws IOException 다음 필터의 입출력이 실패한 경우
     * @throws ServletException 다음 필터에서 요청 처리에 실패한 경우
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        PathContainer path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
        String method = request.getMethod();
        boolean generation = "POST".equals(method) && GENERATION.matches(path);
        boolean bodylessRequest = switch (method) {
            case "GET", "HEAD" -> CONNECTION.matches(path) || GENERATION_STATUS.matches(path) || JOB_LIST.matches(path);
            case "DELETE" -> CONNECTION.matches(path) || REGISTRATION.matches(path) || SIGN_IN.matches(path);
            case "POST" -> CONNECTION.matches(path) || REAUTHENTICATION.matches(path);
            default -> false;
        };
        if (generation || bodylessRequest) {
            try {
                validateOrigin(request, response, "POST".equals(method) || "DELETE".equals(method));
                if (request.getQueryString() != null) {
                    Set<String> allowed = JOB_LIST.matches(path) ? Set.of("page_number", "page_size")
                            : JOB_EVENTS.matches(path) ? Set.of("after") : Set.of();
                    if (allowed.isEmpty() || !allowed.containsAll(request.getParameterMap().keySet())
                            || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) {
                        throw new ApiException(ErrorCode.INVALID_REQUEST);
                    }
                }
                if (bodylessRequest && (request.getContentLengthLong() > 0
                        || request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null)) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
            } catch (ApiException exception) {
                this.handlerExceptionResolver.resolveException(request, response, null, exception);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private void validateOrigin(HttpServletRequest request, HttpServletResponse response, boolean mutation) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String host = getSingleHeader(request, HttpHeaders.HOST);
        if (host == null || !LOOPBACK_ADDRESSES.contains(request.getRemoteAddr())) {
            throw forbidden();
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!isAllowedHost(host, request.getLocalPort()) && !isAllowedHost(host, this.frontendPort)) {
            throw forbidden();
        }
        String origin = getSingleHeader(request, HttpHeaders.ORIGIN);
        String fetchSite = getSingleHeader(request, "Sec-Fetch-Site");
        if ((origin != null && !(request.getScheme() + "://" + host).equals(origin))
                || (fetchSite != null && !"same-origin".equals(fetchSite) && !"none".equals(fetchSite))
                || (mutation && (origin == null || !"1".equals(getSingleHeader(request, REQUEST_HEADER))))) {
            throw forbidden();
        }
    }

    private static String getSingleHeader(HttpServletRequest request, String name) {
        List<String> valueList = Collections.list(request.getHeaders(name));
        if (valueList.size() > 1) {
            throw forbidden();
        }
        return valueList.isEmpty() ? null : valueList.getFirst();
    }

    private static boolean isAllowedHost(String host, int port) {
        return host.equals("localhost:" + port) || host.equals("127.0.0.1:" + port) || host.equals("[::1]:" + port)
                || (port == 80 && Set.of("localhost", "127.0.0.1", "[::1]").contains(host));
    }

    private static ApiException forbidden() {
        return new ApiException(ErrorCode.AI_CONNECTION_FORBIDDEN);
    }
}
