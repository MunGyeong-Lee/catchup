package com.moon.catchup.domain.export;

import java.util.List;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import lombok.Getter;

/** 원본을 바꾸지 않고 한 번의 출력에만 적용할 설정과 미저장 본문을 담는다. */
@Getter
public final class DocumentExportOptionsVo {
    private final DocumentExportFormat format;
    private final boolean preview;
    private final Set<Integer> pages;
    private final int dpi;
    private final String filename;
    private final boolean paragraph;
    private final List<GuidBodyVo> bodyList;
    private final GuidDesignVo design;

    /**
     * 검증한 설정과 불변 본문 목록을 초기화한다.
     * @param format 출력 형식
     * @param preview 미리보기 여부
     * @param pages 원본 페이지 번호 집합
     * @param dpi 이미지 해상도
     * @param filename 출력 제목
     * @param paragraph 문단 본문 여부
     * @param bodyList 변경된 본문
     * @param design 출력용 디자인 변경
     */
    private DocumentExportOptionsVo(DocumentExportFormat format, boolean preview, Set<Integer> pages, int dpi,
                                    String filename, boolean paragraph, List<GuidBodyVo> bodyList,
                                    GuidDesignVo design) {
        this.format = format;
        this.preview = preview;
        this.pages = pages;
        this.dpi = dpi;
        this.filename = filename;
        this.paragraph = paragraph;
        this.bodyList = bodyList;
        this.design = design;
    }

    /**
     * PDF 미리보기와 다운로드 옵션을 검증한다. 선택한 페이지는 문서 순서로 출력한다.
     * @param format 출력 형식
     * @param preview 미리보기 여부
     * @param pageList 원본 페이지 번호 목록. 생략하면 전체
     * @param dpi JPG 해상도
     * @param filename 확장자를 제외한 파일명. 생략하면 저장된 문서 제목
     * @param paragraph 문단 단위의 본문 여부
     * @param bodyList 화면에서 변경한 본문
     * @param design 출력용 디자인 변경
     * @return 요청의 독립적인 출력 설정
     * @throws ApiException PDF 외 미리보기, 잘못된 해상도 또는 빈 페이지 선택·중복 번호
     */
    public static DocumentExportOptionsVo of(DocumentExportFormat format, boolean preview, List<Integer> pageList,
                                             int dpi, String filename, boolean paragraph, List<GuidBodyVo> bodyList,
                                             GuidDesignVo design) {
        Set<Integer> pages = pageList == null ? Set.of() : Set.copyOf(pageList);
        if ((preview && format != DocumentExportFormat.PDF) || (dpi != 150 && dpi != 300)
                || (pageList != null && (pageList.isEmpty() || pages.size() != pageList.size()))) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return new DocumentExportOptionsVo(format, preview, pages, dpi, filename, paragraph, List.copyOf(bodyList), design);
    }
}
