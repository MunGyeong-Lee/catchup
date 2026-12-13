package com.moon.catchup.domain.export;

import java.util.List;
import java.util.Objects;

import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import lombok.Getter;

/** 변환기가 사용하는 문서 제목과 순서 있는 페이지를 담는다. */
@Getter
public final class DocumentExportInputVo {
    private final String title;
    private final List<PageVo> pages;

    /**
     * 제목과 순서가 확정된 페이지를 초기화한다.
     *
     * @param title 문서 제목
     * @param pageList 복사한 페이지 목록
     */
    private DocumentExportInputVo(String title, List<PageVo> pageList) {
        this.title = title;
        this.pages = pageList;
    }

    /**
     * 전달된 순서대로 페이지를 복사한다. 첫 번째 항목이 첫 페이지다.
     *
     * @param title 문서 제목
     * @param pageList 한 페이지 이상의 출력 페이지
     * @return 변환 입력
     * @throws IllegalArgumentException 페이지가 없는 경우
     * @throws NullPointerException 제목, 페이지 목록 또는 페이지가 null인 경우
     */
    public static DocumentExportInputVo of(String title, List<PageVo> pageList) {
        List<PageVo> copiedPageList = List.copyOf(pageList);
        if (copiedPageList.isEmpty()) {
            throw new IllegalArgumentException("Document export requires at least one page");
        }
        return new DocumentExportInputVo(Objects.requireNonNull(title), copiedPageList);
    }

    /** 페이지의 방향과 읽기 순서에 따른 출력 요소를 담는다. */
    @Getter
    public static final class PageVo {
        private final TemplatePageOrientation orientation;
        private final List<ElementVo> elements;

        /**
         * 페이지 방향과 순서가 확정된 요소를 초기화한다.
         *
         * @param orientation 입력에 지정된 페이지 방향
         * @param elementList 복사한 요소 목록
         */
        private PageVo(TemplatePageOrientation orientation, List<ElementVo> elementList) {
            this.orientation = orientation;
            this.elements = elementList;
        }

        /**
         * 페이지를 구성하고 요소를 전달된 순서대로 복사한다.
         *
         * @param orientation 입력에 지정된 페이지 방향. 방향 정보가 없으면 null
         * @param elementList 읽기 순서에 따른 요소 목록. 빈 페이지는 빈 목록
         * @return 출력 페이지
         * @throws NullPointerException 요소 목록 또는 요소가 null인 경우
         */
        public static PageVo of(TemplatePageOrientation orientation, List<ElementVo> elementList) {
            return new PageVo(orientation, List.copyOf(elementList));
        }
    }

    /** 출력 요소와 입력에서 제공한 선택적 그리드 배치를 연결한다. */
    @Getter
    public abstract static sealed class ElementVo permits TextVo, TableVo, ImageVo {
        private final GridTemplateBlockPlacementVo placement;

        /**
         * 입력에서 제공한 배치를 초기화한다.
         *
         * @param placement 선택적 그리드 배치
         */
        private ElementVo(GridTemplateBlockPlacementVo placement) {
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
         */
        private TextVo(String text, GridTemplateBlockPlacementVo placement) {
            super(placement);
            this.text = text;
        }

        /**
         * 입력 텍스트를 그대로 담는다.
         *
         * @param text 줄바꿈을 포함할 수 있는 본문
         * @param placement 그리드 배치. 흐름에 따라 배치할 때는 null
         * @return 텍스트 요소
         * @throws NullPointerException 본문이 null인 경우
         */
        public static TextVo of(String text, GridTemplateBlockPlacementVo placement) {
            return new TextVo(Objects.requireNonNull(text), placement);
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
         */
        private TableVo(List<String> header, List<List<String>> rowList, GridTemplateBlockPlacementVo placement) {
            super(placement);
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
         * @throws NullPointerException 목록, 행 또는 셀이 null인 경우
         */
        public static TableVo of(List<String> header, List<List<String>> rowList,
                                 GridTemplateBlockPlacementVo placement) {
            return new TableVo(List.copyOf(header), rowList.stream().map(List::copyOf).toList(), placement);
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
         */
        private ImageVo(byte[] bytes, String alt, int width, int height, GridTemplateBlockPlacementVo placement) {
            super(placement);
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
         * @throws IllegalArgumentException 이미지 바이트가 비었거나 픽셀 크기가 양수가 아닌 경우
         * @throws NullPointerException 이미지 바이트가 null인 경우
         */
        public static ImageVo of(byte[] bytes, String alt, int width, int height,
                                 GridTemplateBlockPlacementVo placement) {
            if (Objects.requireNonNull(bytes).length == 0 || width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Image bytes and positive pixel dimensions are required");
            }
            return new ImageVo(bytes.clone(), alt, width, height, placement);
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
