package com.moon.catchup.domain.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import org.junit.jupiter.api.Test;

/** 디자인 계층의 스냅샷과 저장·출력에 공통인 입력 제한을 검사한다. */
public class GridPageDesignTest {
    /** 공통 서식과 블록 내부 카드·작성 영역을 원본 수정에서 분리한다. */
    @Test
    public void snapshotsNestedContentAndPageStyle() {
        Map<String, Object> metric = new HashMap<>(Map.of("label", "성과", "value", "42%"));
        List<Object> contentList = new ArrayList<>(List.of(Map.of("type", "METRIC_CARD", "id", "card",
                "areaId", "area", "items", List.of(metric))));
        Map<String, Object> common = new HashMap<>(Map.of("heading", Map.of("fontSize", 24, "bold", true),
                "body", Map.of("fontSize", 11), "accentColor", "#0066ff", "gap", 3));
        GridTemplatePageVo page = sample().withDesign(Map.of("blocks", Map.of("1", block(contentList)),
                "commonStyle", common));
        metric.put("value", "99%");
        common.clear();
        contentList.clear();

        GridTemplatePageVo restored = GridTemplatePageVo.from(page.toStoredFields());
        assertThat(restored.getDesign()).isEqualTo(page.getDesign());
        assertThat(restored.getDesign().toString()).contains("42%", "METRIC_CARD", "areaId", "#0066ff")
                .doesNotContain("99%");
        assertThatThrownBy(() -> restored.getDesign().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(sample().getDesign()).isEmpty();
        assertThat(sample().toStoredFields()).doesNotContainKey("design");
    }

    /** 여백 초과와 잘못된 공통 서식, 실행 가능한 속성 및 중복 요소를 허용하지 않는다. */
    @Test
    public void rejectsInvalidComponentValues() {
        Map<String, Object> text = Map.of("id", "p", "type", "TEXT", "text", "일반 문장");
        Map<String, Object> blocks = Map.of("1", block(List.of(text)));
        List<Map<String, Object>> invalidList = List.of(
                Map.of("blocks", blocks, "margins", Map.of("top", 297)),
                Map.of("blocks", blocks, "commonStyle", Map.of("heading", Map.of("fontSize", 73))),
                Map.of("blocks", blocks, "commonStyle", Map.of("cardColor", "url(external)")),
                Map.of("blocks", Map.of("1", block(List.of(text, text)))),
                Map.of("blocks", Map.of("1", block(List.of(Map.of("id", "p", "type", "TEXT",
                        "html", "<b>본문</b>"))))),
                Map.of("blocks", Map.of("1", block(List.of(Map.of("id", "p", "type", "TEXT",
                        "href", "javascript:void(0)"))))));
        for (Map<String, Object> design : invalidList) {
            assertThatThrownBy(() -> sample().withDesign(design)).isInstanceOfSatisfying(ApiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
    }

    /**
     * PNG 원본 바이트를 보존하고 외부·위장 주소를 읽지 않는다.
     * @throws IOException 검증용 이미지 읽기에 실패한 경우
     */
    @Test
    public void validatesImageFormatAndReturnsOriginalBytes() throws IOException {
        byte[] png = Files.readAllBytes(Path.of("../specs/issues/contracts/fixtures/document-export/workflow.png"));
        String encoded = Base64.getEncoder().encodeToString(png);
        assertThat(GridPageDesign.readImageBytes("data:image/png;base64," + encoded)).isEqualTo(png);
        for (String invalid : List.of("https://example.org/photo.png", "file:///image.png",
                "data:image/svg+xml;base64," + encoded, "data:image/jpeg;base64," + encoded,
                "data:image/png;base64,abc!")) {
            assertThatThrownBy(() -> GridPageDesign.readImageBytes(invalid)).isInstanceOf(ApiException.class);
        }
    }

    /** 부분 서식과 문단의 일치 및 허용 범위를 확인한다. */
    @Test
    public void checksRichTextAndDividerRanges() {
        Map<String, Object> paragraph = Map.of("id", "p", "type", "TEXT", "text", "가나다", "runs",
                List.of(Map.of("text", "가", "bold", true, "fontSize", 72), Map.of("text", "나다", "letterSpacing", -1)),
                "align", "JUSTIFY", "lineHeight", 300, "list", "BULLET");
        Map<String, Object> divider = Map.of("id", "d", "type", "DIVIDER", "style", "DOUBLE", "width", 0.5);
        Map<String, Object> design = Map.of("blocks", Map.of("1", block(List.of(paragraph, divider))));
        assertThat(sample().withDesign(design).getDesign()).isEqualTo(design);
        List<Map<String, Object>> changeList = List.of(Map.of("text", "다른 글"), Map.of("lineHeight", 99),
                Map.of("align", "START"), Map.of("indent", -2), Map.of("list", "HTML"),
                Map.of("runs", List.of(Map.of("text", "가나다", "highlight", "url(test)"))),
                Map.of("runs", List.of(Map.of("text", "가나다", "fontSize", 73))),
                Map.of("type", "DIVIDER", "width", 11));
        for (Map<String, Object> change : changeList) {
            Map<String, Object> invalid = new HashMap<>(paragraph);
            invalid.putAll(change);
            assertThatThrownBy(() -> sample().withDesign(Map.of("blocks", Map.of("1", block(List.of(invalid))))))
                    .isInstanceOf(ApiException.class);
        }
    }

    /** 텍스트 블록이 있는 세로 페이지를 만든다. */
    private static GridTemplatePageVo sample() {
        return GridTemplatePageVo.of(TemplatePageOrientation.PORTRAIT, List.of(GridTemplateBlockVo.of(1,
                TemplateBlockType.TEXT, null, GridTemplateBlockPlacementVo.of(1, 1, 12, 1))));
    }

    /** 여백 안쪽 기준의 좌표와 작성 콘텐츠를 결합한다. */
    private static Map<String, Object> block(List<?> contentList) {
        return Map.of("x", 5, "y", 10, "width", 60, "height", 45, "zIndex", 0, "content", contentList);
    }
}
