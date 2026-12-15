package com.moon.catchup.controller.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * 연결 관리와 생성 접수 API에 루프백 접속과 브라우저 출처 제한을 적용한다.
 *
 * <p>실제 백엔드 포트와 Vite 프록시가 사용하는 로컬 프론트 포트만 허용한다.
 * 변경 요청에는 같은 Host의 Origin과 커스텀 헤더를 요구해 브라우저 폼과
 * 교차 출처의 단순 요청을 차단한다. 프록시 전달 헤더로 출처를 판정하지 않는다.
 */
@Component
public class AiConnectionRequestGuard {
    private static final String REQUEST_HEADER = "X-Catchup-Request";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private final int frontendPort;

    /**
     * 루프백 프론트 프록시가 표시하는 포트를 설정한다.
     *
     * @param frontendPort Vite에서 사용하는 로컬 포트
     */
    public AiConnectionRequestGuard(@Value("${catchup.ai.management.frontend-port}") int frontendPort) {
        this.frontendPort = frontendPort;
    }

    /**
     * 로컬 관리 경계 및 상태 변경 요청의 CSRF 방어 조건을 확인한다.
     *
     * @param request 주소, Host, Origin 및 요청 헤더를 확인할 요청
     * @param response 캐시 금지 헤더를 설정할 응답
     * @param mutation 연결 시작, 재인증 또는 해제 요청이면 true
     * @throws ApiException 출처가 허용되지 않거나 요청에 본문 또는 쿼리가 있는 경우
     */
    public void validate(HttpServletRequest request, HttpServletResponse response, boolean mutation) {
        validateOrigin(request, response, mutation);
        if (request.getContentLengthLong() > 0 || request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    /**
     * JSON 본문을 사용하는 생성 접수의 출처와 쿼리 부재를 확인한다.
     * @param request 생성 요청
     * @param response 캐시 금지 응답
     * @throws ApiException 출처 또는 쿼리 조건을 위반한 경우
     */
    public void validateGeneration(HttpServletRequest request, HttpServletResponse response) {
        validateOrigin(request, response, true);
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
        if (request.getQueryString() != null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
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
