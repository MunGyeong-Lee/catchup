package com.moon.catchup.service.export;

import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.fields;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.number;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.BlockCapacityVo;
import com.moon.catchup.domain.export.BlockCapacityVo.AreaVo;
import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentTextStyleVo;
import com.moon.catchup.domain.template.GridPageDesign;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/** 편집기와 생성 요청의 작성 권장량 및 현재 출력 초과량을 계산한다. */
public final class BlockCapacityService {
    private static final double RECOMMENDED_RATIO = 0.85;

    private BlockCapacityService() {
    }

    /**
     * 출력과 같은 글꼴·폭으로 고정 콘텐츠를 먼저 측정하고 남은 공간을 영역별 가중치로 배분한다.
     * <p>권장량은 한글 전각 기준이며 실제 초과는 부분 서식과 명시적인 줄바꿈까지 적용해 별도로 센다.
     * @param block 여백 안쪽의 블록 배치와 콘텐츠
     * @param commonStyle 페이지 공통 서식
     * @return 공백 포함 글자 수, 권장량 및 초과 줄 수
     * @throws ApiException 서식 또는 사용한 글자가 유효하지 않거나 글꼴을 열 수 없는 경우
     */
    public static BlockCapacityVo measure(Map<String, Object> block, Map<String, Object> commonStyle) {
        Map<String, Object> layout = new HashMap<>(block);
        layout.put("x", 0);
        layout.put("y", 0);
        layout.put("zIndex", 0);
        GridPageDesign.validateForMeasurement(layout, commonStyle);
        List<?> contentList = layout.get("content") instanceof List<?> items ? items : List.of();
        List<?> areaList = block.get("areas") instanceof List<?> areas && !areas.isEmpty()
                ? areas : List.of(Map.of("id", "body"));
        boolean explicit = areaList.stream().anyMatch(value -> !"body".equals(((Map<?, ?>) value).get("id")));
        List<Object> fixedList = new ArrayList<>();
        List<Object> editableList = new ArrayList<>();
        for (Object value : contentList) {
            Map<?, ?> item = (Map<?, ?>) value;
            if ("AREA".equals(item.get("type"))) continue;
            if ((explicit || "AI".equals(layout.get("mode"))) && !item.containsKey("areaId")) fixedList.add(item);
            if (!explicit || item.containsKey("areaId")) editableList.add(item);
        }
        TextVo text = TextVo.of(DocumentExportInputReader.getDefaultContent(layout), null, 1);
        PageVo page = page(layout, commonStyle, text);
        DocumentBlockBoundsVo bounds = DocumentBlockBoundsVo.of(page, text).contentBounds(page, text);
        String current = DocumentExportInputReader.getDefaultContent(Map.of("content", editableList));
        try (PDDocument pdf = new PDDocument(); InputStream stream = DocumentRenderingSettings.openKoreanFont()) {
            PDType0Font font = PDType0Font.load(pdf, stream, true);
            RichTextLayout measured = RichTextLayout.measure(font, page, text, bounds, null);
            float remaining = bounds.getHeight();
            if (!fixedList.isEmpty()) {
                Map<String, Object> fixed = new HashMap<>(layout);
                fixed.put("content", fixedList);
                TextVo fixedText = TextVo.of(DocumentExportInputReader.getDefaultContent(fixed), null, 1);
                remaining -= RichTextLayout.measure(font, page(fixed, commonStyle, fixedText), fixedText, bounds, null)
                        .getTotalHeight();
            }
            List<AreaVo> resultList = distribute(areaList, DocumentTextStyleVo.of(page, text).getFontSize(),
                    bounds.getWidth(), Math.max(0, remaining), font.getStringWidth("가") / 1000);
            return BlockCapacityVo.of(current.codePointCount(0, current.length()), measured.getOverflowLines(), resultList);
        } catch (IOException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    /**
     * 페이지에서 이미 결정한 블록 치수와 공통 서식을 출력 모델에 연결한다.
     * @param block 대상 블록
     * @param style 페이지 공통 서식
     * @param text 측정할 본문
     * @return 측정용 한 블록 페이지
     */
    private static PageVo page(Map<String, Object> block, Map<String, Object> style, TextVo text) {
        return PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(text), 1, 16,
                Map.of("blocks", Map.of("1", block), "commonStyle", style));
    }

    /**
     * 가중치에 따라 면적을 나누고 각 영역의 글자 크기와 줄 높이를 반영한다.
     * @param areaList 검증된 작성 영역
     * @param defaultSize 본문 크기(pt)
     * @param width 사용 가능한 한 줄 너비(pt)
     * @param height 고정 콘텐츠를 뺀 높이(pt)
     * @param advance 한글 전각 글자의 상대 너비
     * @return 원본 순서의 영역별 권장 글자 수
     */
    private static List<AreaVo> distribute(List<?> areaList, float defaultSize, float width, float height, float advance) {
        double total = areaList.stream().mapToDouble(value -> number((Map<?, ?>) value, "ratio", 1)).sum();
        List<AreaVo> resultList = new ArrayList<>();
        for (Object value : areaList) {
            Map<?, ?> area = (Map<?, ?>) value;
            Map<?, ?> style = fields(area, "style");
            float size = number(style, "fontSize", defaultSize);
            float lineHeight = size * number(style, "lineHeight", 150) / 100;
            double rows = Math.floor(height / lineHeight);
            double columns = Math.floor(width / (size * advance));
            double ratio = number(area, "ratio", 1) / total;
            resultList.add(AreaVo.of((String) area.get("id"), (int) (rows * columns * ratio * RECOMMENDED_RATIO)));
        }
        return resultList;
    }
}
