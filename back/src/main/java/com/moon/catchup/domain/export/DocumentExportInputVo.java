package com.moon.catchup.domain.export;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import lombok.Getter;

/**
 * 변환기가 사용하는 문서 제목과 순서 있는 페이지를 담는다.
 *
 * <p>변환 전 제목과 본문의 필수 여부, 페이지 존재 여부, 이미지 원본과 픽셀 크기의 유효성은
 * 변환을 요청하는 서비스가 검증한다. 이 값 객체는 전달받은 값을 담고 컬렉션과 바이트 배열을 복사한다.
 */
@Getter
public final class DocumentExportInputVo {
    private final int dpi;
    private final String title;
    private final List<PageVo> pages;

    /**
     * 제목과 순서가 확정된 페이지를 초기화한다.
     *
     * @param dpi JPG 출력 해상도
     * @param title 문서 제목
     * @param pageList 복사한 페이지 목록
     */
    private DocumentExportInputVo(String title, List<PageVo> pageList, int dpi) {
        this.dpi = dpi;
        this.title = title;
        this.pages = pageList;
    }

    /**
     * 전달된 순서대로 페이지를 복사한다. 첫 번째 항목이 첫 페이지다.
     *
     * @param title 문서 제목
     * @param pageList 출력 페이지 목록
     * @return 변환 입력
     * @throws NullPointerException 복사할 페이지 목록 또는 목록의 항목이 null인 경우
     */
    public static DocumentExportInputVo of(String title, List<PageVo> pageList) {
        return new DocumentExportInputVo(title, List.copyOf(pageList), 150);
    }

    /**
     * 검증된 출력 설정과 원본 순서의 선택 페이지를 담는다.
     * @param title 파일명에 사용할 제목
     * @param pageList 선택한 페이지
     * @param dpi JPG 해상도
     * @return 변환 입력
     */
    public static DocumentExportInputVo of(String title, List<PageVo> pageList, int dpi) {
        return new DocumentExportInputVo(title, List.copyOf(pageList), dpi);
    }

    /** 페이지의 방향과 읽기 순서에 따른 출력 요소를 담는다. */
    @Getter
    public static final class PageVo {
        private final int pageNumber;
        private final int gridRowCount;
        private final Map<String, Object> design;
        private final TemplatePageOrientation orientation;
        private final List<ElementVo> elements;

        /**
         * 페이지 방향과 순서가 확정된 요소를 초기화한다.
         *
         * @param pageNumber 원본 페이지 번호
         * @param gridRowCount 빈칸을 포함한 행 수
         * @param design 검증된 페이지 디자인
         * @param orientation 입력에 지정된 페이지 방향
         * @param elementList 복사한 요소 목록
         */
        private PageVo(TemplatePageOrientation orientation, List<ElementVo> elementList, int pageNumber,
                       int gridRowCount, Map<String, Object> design) {
            this.design = Map.copyOf(design);
            this.pageNumber = pageNumber;
            this.gridRowCount = gridRowCount;
            this.orientation = orientation;
            this.elements = elementList;
        }

        /**
         * 페이지를 구성하고 요소를 전달된 순서대로 복사한다.
         *
         * @param orientation 입력에 지정된 페이지 방향. 방향 정보가 없으면 null
         * @param elementList 읽기 순서에 따른 요소 목록. 빈 페이지는 빈 목록
         * @return 출력 페이지
         * @throws NullPointerException 복사할 요소 목록 또는 목록의 항목이 null인 경우
         */
        public static PageVo of(TemplatePageOrientation orientation, List<ElementVo> elementList) {
            return new PageVo(orientation, List.copyOf(elementList), 0, 16, Map.of());
        }

        /**
         * 페이지 선택 전의 번호와 비어 있는 블록을 포함한 그리드 크기를 유지한다.
         * @param orientation 용지 방향
         * @param elementList 출력할 요소
         * @param pageNumber 원본 문서에서 1부터 시작하는 페이지 번호
         * @param gridRowCount 편집기의 전체 행 수
         * @return 출력 페이지
         */
        public static PageVo of(TemplatePageOrientation orientation, List<ElementVo> elementList, int pageNumber,
                                int gridRowCount) {
            return of(orientation, elementList, pageNumber, gridRowCount, Map.of());
        }

        /**
         * 원본 페이지와 해당 페이지에만 적용할 디자인을 함께 전달한다.
         * @param orientation 용지 방향
         * @param elementList 출력 요소
         * @param pageNumber 원본 페이지 번호
         * @param gridRowCount 기존 그리드 행 수
         * @param design 검증된 페이지 디자인. 기존 그리드는 빈 맵
         * @return 렌더링할 페이지
         */
        public static PageVo of(TemplatePageOrientation orientation, List<ElementVo> elementList, int pageNumber,
                                int gridRowCount, Map<String, Object> design) {
            return new PageVo(orientation, List.copyOf(elementList), pageNumber, gridRowCount, design);
        }
    }

    /** 출력 요소와 입력에서 제공한 선택적 그리드 배치를 연결한다. */
    @Getter
    public abstract static sealed class ElementVo permits TextVo, TableVo, ImageVo {
        private final int blockId;
        private final GridTemplateBlockPlacementVo placement;

        /**
         * 입력에서 제공한 배치를 초기화한다.
         *
         * @param placement 선택적 그리드 배치
         * @param blockId 그리드 블록 식별자. 문단은 0
         */
        private ElementVo(GridTemplateBlockPlacementVo placement, int blockId) {
            this.blockId = blockId;
            this.placement = placement;
        }
    }

    /** 줄바꿈을 포함한 출력 본문을 담는다. */
    @Getter
    public static final class TextVo extends ElementVo {
        private final String text;

        /**
         * 본문과 선택적 그리드 배치를 초기화한다.
         *
         * @param text 본문
         * @param placement 선택적 그리드 배치
         * @param blockId 그리드 블록 식별자. 문단은 0
         */
        private TextVo(String text, GridTemplateBlockPlacementVo placement, int blockId) {
            super(placement, blockId);
            this.text = text;
        }

        /**
         * 입력 텍스트를 그대로 담는다.
         *
         * @param text 줄바꿈을 포함할 수 있는 본문
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @return 텍스트 요소
         */
        public static TextVo of(String text, GridTemplateBlockPlacementVo placement) {
            return of(text, placement, 0);
        }

        /**
         * 입력 텍스트를 그대로 담는다.
         *
         * @param text 줄바꿈을 포함할 수 있는 본문
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @param blockId 그리드 블록 식별자
         * @return 텍스트 요소
         */
        public static TextVo of(String text, GridTemplateBlockPlacementVo placement, int blockId) {
            return new TextVo(text, placement, blockId);
        }
    }

    /** 렌더러에 전달할 표의 머리글과 셀을 담는다. */
    @Getter
    public static final class TableVo extends ElementVo {
        private final List<String> header;
        private final List<List<String>> rows;

        /**
         * 복사한 표 셀과 선택적 그리드 배치를 초기화한다.
         *
         * @param header 머리글 셀 목록
         * @param rowList 본문 행과 셀 목록
         * @param placement 선택적 그리드 배치
         * @param blockId 그리드 블록 식별자. 문단은 0
         */
        private TableVo(List<String> header, List<List<String>> rowList,
                        GridTemplateBlockPlacementVo placement, int blockId) {
            super(placement, blockId);
            this.header = header;
            this.rows = rowList;
        }

        /**
         * 머리글과 셀을 행과 열의 입력 순서대로 복사한다.
         *
         * @param header 머리글 셀 목록. 머리글이 없으면 빈 목록
         * @param rowList 본문 행 목록과 각 행의 셀 목록
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @return 표 요소
         * @throws NullPointerException 복사할 목록, 행 또는 셀이 null인 경우
         */
        public static TableVo of(List<String> header, List<List<String>> rowList,
                                 GridTemplateBlockPlacementVo placement) {
            return of(header, rowList, placement, 0);
        }

        /**
         * 머리글과 셀을 행과 열의 입력 순서대로 복사한다.
         *
         * @param header 머리글 셀 목록. 머리글이 없으면 빈 목록
         * @param rowList 본문 행 목록과 각 행의 셀 목록
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @param blockId 그리드 블록 식별자
         * @return 표 요소
         * @throws NullPointerException 복사할 목록, 행 또는 셀이 null인 경우
         */
        public static TableVo of(List<String> header, List<List<String>> rowList,
                                 GridTemplateBlockPlacementVo placement, int blockId) {
            return new TableVo(List.copyOf(header), rowList.stream().map(List::copyOf).toList(), placement, blockId);
        }
    }

    /** 읽기를 마친 원본 이미지 바이트와 픽셀 크기를 담는다. */
    @Getter
    public static final class ImageVo extends ElementVo {
        private final byte[] bytes;
        private final String alt;
        private final int width;
        private final int height;

        /**
         * 복사한 이미지 원본과 메타데이터를 초기화한다.
         *
         * @param bytes 복사한 원본 바이트
         * @param alt 대체 설명
         * @param width 픽셀 너비
         * @param height 픽셀 높이
         * @param placement 선택적 그리드 배치
         * @param blockId 그리드 블록 식별자. 문단은 0
         */
        private ImageVo(byte[] bytes, String alt, int width, int height,
                        GridTemplateBlockPlacementVo placement, int blockId) {
            super(placement, blockId);
            this.bytes = bytes;
            this.alt = alt;
            this.width = width;
            this.height = height;
        }

        /**
         * 이미지 바이트를 복사하고 입력에서 제공한 픽셀 크기를 담는다.
         *
         * @param bytes 읽기를 마친 원본 이미지 바이트
         * @param alt 대체 설명. 제공되지 않으면 null
         * @param width 원본의 픽셀 너비
         * @param height 원본의 픽셀 높이
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @return 이미지 요소
         * @throws NullPointerException 복사할 이미지 바이트 배열이 null인 경우
         */
        public static ImageVo of(byte[] bytes, String alt, int width, int height,
                                 GridTemplateBlockPlacementVo placement) {
            return of(bytes, alt, width, height, placement, 0);
        }

        /**
         * 이미지 바이트를 복사하고 입력에서 제공한 픽셀 크기를 담는다.
         *
         * @param bytes 읽기를 마친 원본 이미지 바이트
         * @param alt 대체 설명. 제공되지 않으면 null
         * @param width 원본의 픽셀 너비
         * @param height 원본의 픽셀 높이
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @param blockId 그리드 블록 식별자
         * @return 이미지 요소
         * @throws NullPointerException 복사할 이미지 바이트 배열이 null인 경우
         */
        public static ImageVo of(byte[] bytes, String alt, int width, int height,
                                 GridTemplateBlockPlacementVo placement, int blockId) {
            return new ImageVo(bytes.clone(), alt, width, height, placement, blockId);
        }

        /**
         * 전체 배열을 복사하지 않고 이미지 원본의 존재 여부를 확인한다.
         *
         * @return 원본 바이트가 하나 이상이면 true
         */
        public boolean hasContent() {
            return this.bytes.length > 0;
        }

        /**
         * 원본 이미지 바이트의 복사본을 반환한다.
         *
         * @return 호출자가 사용할 이미지 바이트
         */
        public byte[] getBytes() {
            return this.bytes.clone();
        }
    }
}
