package com.moon.catchup.config.document;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

import com.moon.catchup.domain.template.TemplatePageOrientation;

/**
 * 문서 출력에 공통으로 적용하는 여백과 한글 글꼴을 제공한다.
 *
 * <p>용지는 {@link TemplatePageOrientation}의
 * A4 치수를 따르며 기존 그리드는 20 mm, 자유 배치는 지정한 여백(기본 15 mm)을 적용한다. PDF는 포인트
 * (mm × 72 / 25.4), DOCX는 가장 가까운 트윕(mm × 1440 / 25.4)으로 환산한다.
 *
 * <p>PDFBox는 TTF를 PDF에 서브셋으로 임베딩한다. JPG는 PDFBox로 해당 페이지를
 * 래스터화하고 Java 21 ImageIO의 JPEG 작성기를 사용한다. Apache POI XWPF는
 * DOCX의 편집 가능한 문단·표를 만들고 Latin과 East Asian 글꼴에 같은 이름을 지정한다.
 * DOCX에 Noto Sans KR을 포함해 내장 글꼴을 지원하는 뷰어에서 본문을 표시한다.
 * 사용 글자를 서브셋으로 담고 FontBox의 유니코드 매핑 형식 밖이면 원본 글꼴을 사용한다.
 * 뷰어가 내장 글꼴을 무시하거나 문서에 없던 글자를 입력하면 현지 글꼴 설정에 따라 표시가 달라질 수 있다.
 * PDFBox와 POI 배포 시 각 배포물의 Apache-2.0 라이선스와 NOTICE를 보존한다.
 * <a href="https://pdfbox.apache.org/">PDFBox</a>,
 * <a href="https://poi.apache.org/legal.html">POI</a>,
 * <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/javax/imageio/package-summary.html">ImageIO</a>를 참고한다.
 *
 * <p>서버는 <a href="https://github.com/google/fonts/tree/main/ofl/notosanskr">Google Fonts의 Noto Sans KR 가변 글꼴</a>에서
 * 400 굵기를 추출한 TTF를 사용한다. 같은 글꼴을 웹에서는 WOFF2로 제공한다. SIL OFL 1.1에 따라 글꼴을 소프트웨어와 함께 배포할 때 저작권과 라이선스
 * 전문(fonts/noto-sans-kr/OFL.txt)을 포함한다. 글꼴 자체의 단독 판매는 금지되며,
 * 수정본에도 OFL이 적용되고 예약 이름 사용에는 저작권자의 허가가 필요하다.
 * 문서에 임베딩해도 문서에 OFL이 적용되지는 않는다.
 * <a href="https://openfontlicense.org/ofl-faq/">SIL OFL FAQ</a>를 참고한다.
 */
public final class DocumentRenderingSettings {

    public static final int PAGE_MARGIN_MILLIMETERS = 20;
    public static final String KOREAN_FONT_FAMILY = "Noto Sans KR";

    private static final String KOREAN_FONT_RESOURCE = "/fonts/noto-sans-kr/NotoSansKR-Regular.ttf";

    private DocumentRenderingSettings() {
    }

    /**
     * 클래스패스에서 한글 출력에 사용할 Regular TTF를 연다.
     *
     * @return 호출자가 닫아야 하는 글꼴 스트림
     * @throws IOException 글꼴 리소스를 찾을 수 없는 경우
     */
    public static InputStream openKoreanFont() throws IOException {
        InputStream fontStream = DocumentRenderingSettings.class.getResourceAsStream(KOREAN_FONT_RESOURCE);
        if (fontStream == null) {
            throw new FileNotFoundException(KOREAN_FONT_RESOURCE);
        }
        return fontStream;
    }
}
