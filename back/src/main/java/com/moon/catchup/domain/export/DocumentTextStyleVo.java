package com.moon.catchup.domain.export;

import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.fields;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.number;

import java.util.Map;

import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import lombok.Getter;

/** 페이지 공통 본문 서식 위에 블록에서 지정한 항목만 덮어쓴다. */
@Getter
public final class DocumentTextStyleVo {
    private final float fontSize;
    private final boolean bold;
    private final String color;

    /**
     * 실제 측정과 출력에 사용할 본문 속성을 보관한다.
     * @param fontSize 글자 크기(포인트)
     * @param bold 굵게 표시할지 여부
     * @param color 여섯 자리 RGB
     */
    private DocumentTextStyleVo(float fontSize, boolean bold, String color) {
        this.fontSize = fontSize;
        this.bold = bold;
        this.color = color;
    }

    /**
     * 개별 서식, 페이지 공통 서식, 기본값 순서로 각 항목을 선택한다.
     * @param page 원본 페이지
     * @param element 대상 블록
     * @return PDF와 DOCX에 공통으로 사용할 본문 서식
     */
    public static DocumentTextStyleVo of(PageVo page, ElementVo element) {
        Map<?, ?> common = fields(fields(page.getDesign(), "commonStyle"), "body");
        Map<?, ?> body = fields(DocumentBlockBoundsVo.style(page, element), "body");
        float size = number(body, "fontSize", number(common, "fontSize", 11));
        boolean bold = body.get("bold") instanceof Boolean value ? value : Boolean.TRUE.equals(common.get("bold"));
        Object color = body.get("color") instanceof String individual ? individual : common.get("color");
        String rgb = color instanceof String hex && hex.matches("#[0-9a-fA-F]{6}") ? hex.substring(1) : "000000";
        return new DocumentTextStyleVo(Math.clamp(size, 6, 72), bold, rgb);
    }
}
