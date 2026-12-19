package com.moon.catchup.domain.export;

import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.number;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 텍스트와 카드 항목의 문단 설정 및 순서가 보존된 서식 구간을 담는다. */
@Getter
public final class DocumentParagraphVo {
    private final List<RunVo> runList;
    private final String align;
    private final float lineHeight;
    private final float spaceBefore;
    private final float spaceAfter;
    private final float indent;

    /**
     * 문단 간격과 들여쓰기는 포인트, 줄 간격은 배율로 변환한다.
     * @param paragraph 저장한 문단 설정
     * @param runList 실제 출력할 서식 구간
     */
    private DocumentParagraphVo(Map<?, ?> paragraph, List<RunVo> runList) {
        this.runList = List.copyOf(runList);
        this.align = paragraph.get("align") instanceof String value ? value : "LEFT";
        this.lineHeight = number(paragraph, "lineHeight", 150) / 100;
        this.spaceBefore = number(paragraph, "spaceBefore", 0);
        this.spaceAfter = number(paragraph, "spaceAfter", 0);
        this.indent = number(paragraph, "indent", 0);
    }

    /**
     * 사용자가 입력한 줄바꿈과 목록 표시를 포함해 한 문단을 구성한다.
     * @param paragraph 저장한 내용과 서식
     * @param prefix 현재 목록의 기호 또는 번호, 일반 문단이면 빈 문자열
     * @param body 블록에서 상속할 본문 서식
     * @return 문단 하나의 출력 입력
     */
    public static DocumentParagraphVo of(Map<?, ?> paragraph, String prefix, DocumentTextStyleVo body) {
        List<RunVo> runList = new ArrayList<>();
        if (!prefix.isEmpty()) {
            runList.add(RunVo.of(prefix, Map.of(), body));
        }
        if (paragraph.get("runs") instanceof List<?> runs && !runs.isEmpty()) {
            for (Object value : runs) {
                if (value instanceof Map<?, ?> run && run.get("text") instanceof String text) {
                    runList.add(RunVo.of(text, run, body));
                }
            }
        } else {
            String text = paragraph.get("text") instanceof String value ? value : "";
            runList.add(RunVo.of(text, paragraph, body));
        }
        return new DocumentParagraphVo(paragraph, runList);
    }

    /**
     * 제목 또는 이름과 값처럼 한 묶음으로 배치할 카드 항목을 만든다.
     * @param runList 출력 순서의 텍스트와 서식
     * @return 카드 내부 문단
     */
    public static DocumentParagraphVo card(List<RunVo> runList) {
        return new DocumentParagraphVo(Map.of(), runList);
    }

    /** 문단 안에서 서로 다른 스타일을 갖는 텍스트 구간이다. */
    @Getter
    public static final class RunVo {
        private final String text;
        private final float size;
        private final float spacing;
        private final String color;
        private final String highlight;
        private final String href;
        private final boolean bold;
        private final boolean italic;
        private final boolean underline;
        private final boolean strike;

        /**
         * 지정한 서식과 상속값을 합쳐 최종 출력 속성을 보존한다.
         * @param text 본문 일부
         * @param style 구간 서식
         * @param body 기본 서식
         */
        private RunVo(String text, Map<?, ?> style, DocumentTextStyleVo body) {
            this.text = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
            this.size = Math.clamp(number(style, "fontSize", body.getFontSize()), 6, 72);
            this.spacing = number(style, "letterSpacing", 0);
            this.color = rgb(style.get("color"), body.getColor());
            this.highlight = rgb(style.get("highlight"), null);
            this.href = style.get("href") instanceof String link ? link : null;
            this.bold = style.get("bold") instanceof Boolean value ? value : body.isBold();
            this.italic = Boolean.TRUE.equals(style.get("italic"));
            this.underline = Boolean.TRUE.equals(style.get("underline"));
            this.strike = Boolean.TRUE.equals(style.get("strike"));
        }

        /**
         * 선택 구간의 스타일을 확정한다.
         * @param text 표시할 텍스트
         * @param style 부분 서식
         * @param body 블록 기본 서식
         * @return 적용할 구간
         */
        public static RunVo of(String text, Map<?, ?> style, DocumentTextStyleVo body) {
            return new RunVo(text, style, body);
        }

        /**
         * 불투명한 색상만 여섯 자리 RGB로 읽는다.
         * @param color 색상 코드
         * @param fallback 서식을 초기화한 경우 기본값
         * @return 출력용 RGB 또는 기본값
         */
        private static String rgb(Object color, String fallback) {
            return color instanceof String value && value.matches("#[0-9a-fA-F]{6}") ? value.substring(1) : fallback;
        }
    }
}
