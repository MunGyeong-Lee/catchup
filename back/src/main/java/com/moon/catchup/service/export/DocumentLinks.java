package com.moon.catchup.service.export;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/** PDF와 DOCX에서 본문에 적힌 웹 주소의 범위를 동일하게 식별한다. */
public final class DocumentLinks {
    public static final Pattern HTTP_URL = Pattern.compile("(?i)https?://[^\\s<>\"']+", Pattern.UNICODE_CHARACTER_CLASS);

    private DocumentLinks() {
    }

    /**
     * 실제 링크를 만들 수 있는 HTTP(S) 주소를 변환한다.
     * @param address 본문에서 찾은 주소 후보
     * @return 외부 링크로 저장할 ASCII 주소. 호스트가 없거나 문법이 잘못되면 null
     */
    public static String getTarget(String address) {
        try {
            URI uri = new URI(address);
            if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))) {
                return null;
            }
            return uri.toASCIIString();
        } catch (URISyntaxException invalidUrl) {
            return null;
        }
    }
}
