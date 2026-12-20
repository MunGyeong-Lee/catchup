package com.moon.catchup.service.export;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentExportOptionsVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.guid.GuidTableVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.guid.GuidImageStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 저장된 가이드 한 버전에서 렌더러의 입력을 구성한다.
 *
 * <p>문서 제목은 메타데이터로만 전달한다. 블록 제목과 자기소개서 질문은 본문에 추가하지 않는다.
 * 임시 본문은 해당 출력에만 적용한다. 미등록 표·이미지는 생략하고 빈 문자열, 공백, 줄바꿈과 빈 페이지를 유지한다.
 */
@Service
@RequiredArgsConstructor
public class DocumentExportInputReader {
    private final GuidRepository guidRepository;
    private final GuidImageStorage guidImageStorage;

    /** 페이지마다 반복될 수 있는 블록 또는 문단 식별자를 구분한다. */
    private record Target(int pageNumber, int targetId) {}

    /**
     * 템플릿 복사본의 페이지와 대상 순서로 출력 입력을 읽는다.
     *
     * <p>PostgreSQL 공유 잠금에는 쓰기 가능한 트랜잭션이 필요하다. 독립 트랜잭션에서 가이드 행을
     * 잠그고 모든 PNG 사본을 읽은 뒤 반환 전에 잠금을 해제해 렌더링 중에는 편집을 허용한다.
     *
     * @param guidId 저장된 가이드 식별자
     * @return DB와 파일 저장소에서 분리된 출력 입력
     * @throws ApiException 가이드가 없으면 GUID_NOT_FOUND, 참조한 PNG 누락·손상·읽기 실패 시 INTERNAL_ERROR
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DocumentExportInputVo getInput(long guidId) {
        return this.getInput(guidId, null);
    }

    /**
     * 저장된 스냅샷의 텍스트 대상만 한시적으로 대체하고 요청한 원본 페이지를 순서대로 읽는다.
     * @param guidId 가이드 식별자
     * @param options 출력 옵션. null이면 저장된 전체 문서
     * @return 영속 상태와 분리된 출력 입력
     * @throws ApiException 대상 유형·위치가 다르거나 같은 위치가 중복된 경우
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DocumentExportInputVo getInput(long guidId, DocumentExportOptionsVo options) {
        GuidEntity guid = this.guidRepository.findForShareByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        Map<Target, String> bodyByTarget = new HashMap<>();
        for (GuidBodyVo body : GuidBodyVo.restoreList(guid.getContent())) {
            bodyByTarget.put(new Target(body.getPageNumber(), body.getTargetId()), body.getText());
        }
        boolean paragraph = guid.getGuidType() == GuidType.COVER_LETTER;
        Map<Target, String> overrides = new HashMap<>();
        if (options != null) {
            for (GuidBodyVo body : options.getBodyList()) {
                Target target = new Target(body.getPageNumber(), body.getTargetId());
                if (paragraph != options.isParagraph() || overrides.put(target, body.getText()) != null) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
            }
        }
        GuidDesignVo design = options == null ? GuidDesignVo.of(null) : options.getDesign();
        if (paragraph && !design.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        List<PageVo> pageList = paragraph
                ? this.getParagraphPages(guid, bodyByTarget, overrides)
                : this.getGridPages(guid, bodyByTarget, overrides, design);
        if (!overrides.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        if (options == null) return DocumentExportInputVo.of(guid.getTitle(), pageList);
        if (!options.getPages().isEmpty()) {
            pageList = pageList.stream().filter(page -> options.getPages().contains(page.getPageNumber())).toList();
            if (pageList.size() != options.getPages().size()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        String title = options.getFilename() == null ? guid.getTitle() : options.getFilename();
        return DocumentExportInputVo.of(title, pageList, options.getDpi());
    }

    /**
     * 자기소개서의 저장된 문단을 방향과 격자 지정 없이 배치한다.
     *
     * @param guid 잠근 자기소개서
     * @param overrides 대상을 확인할 때마다 소비하는 임시 본문
     * @param bodyByTarget 페이지와 문단별 저장 본문
     * @return 복사본 순서의 페이지 목록
     */
    private List<PageVo> getParagraphPages(GuidEntity guid, Map<Target, String> bodyByTarget,
                                          Map<Target, String> overrides) {
        ParagraphTemplateStructureVo structure = ParagraphTemplateStructureVo.from(
                (Map<?, ?>) guid.getContent().get("templateStructure"));
        List<PageVo> pageList = new ArrayList<>();
        for (ParagraphTemplatePageVo page : structure.getPages()) {
            List<ElementVo> elementList = new ArrayList<>();
            for (int paragraphId : page.getParagraphIds()) {
                Target target = new Target(pageList.size() + 1, paragraphId);
                String text = overrides.containsKey(target) ? overrides.remove(target) : bodyByTarget.get(target);
                if (text != null) {
                    elementList.add(TextVo.of(text, null));
                }
            }
            pageList.add(PageVo.of(null, elementList, pageList.size() + 1, 0));
        }
        return pageList;
    }

    /**
     * 그리드 각 블록에 같은 페이지의 저장 자료를 연결하고 등록된 PNG 사본을 읽는다.
     *
     * @param guid 잠근 그리드 가이드
     * @param design 저장된 블록에 적용할 임시 디자인
     * @param overrides 대상을 확인할 때마다 소비하는 임시 본문
     * @param bodyByTarget 페이지와 블록별 저장 본문
     * @return 방향과 블록 배치를 보존한 페이지 목록
     * @throws ApiException 참조한 PNG를 읽을 수 없는 경우
     */
    private List<PageVo> getGridPages(GuidEntity guid, Map<Target, String> bodyByTarget,
                                          Map<Target, String> overrides, GuidDesignVo design) {
        GridGuidContentVo grid = GridGuidContentVo.from(guid.getContent());
        Map<Target, GuidTableVo> tableByTarget = new HashMap<>();
        for (GuidTableVo table : grid.getTables()) {
            tableByTarget.put(new Target(table.getPageNumber(), table.getBlockId()), table);
        }
        Map<Target, GuidImageVo> imageByTarget = new HashMap<>();
        for (GuidImageVo image : grid.getImages()) {
            imageByTarget.put(new Target(image.getPageNumber(), image.getBlockId()), image);
        }
        List<PageVo> pageList = new ArrayList<>();
        for (GridTemplatePageVo page : design.apply(grid.getTemplateStructure()).getPages()) {
            List<ElementVo> elementList = new ArrayList<>();
            // 빈 블록도 편집기에서 차지한 행을 유지한다.
            int gridRowCount = 16;
            for (GridTemplateBlockVo block : page.getBlocks()) {
                Target target = new Target(pageList.size() + 1, block.getId());
                gridRowCount = Math.max(gridRowCount, block.getPlacement().getRow() - 1
                        + block.getPlacement().getRowSpan());
                Map<?, ?> layout = DocumentBlockBoundsVo.fields(DocumentBlockBoundsVo.fields(page.getDesign(), "blocks"),
                        Integer.toString(block.getId()));
                int previousSize = elementList.size();
                switch (block.getType()) {
                    case TEXT -> {
                        String text = overrides.containsKey(target)
                                ? overrides.remove(target) : bodyByTarget.get(target);
                        if (text != null) {
                            elementList.add(TextVo.of(text, block.getPlacement(), block.getId()));
                        }
                    }
                    case TABLE -> {
                        GuidTableVo table = tableByTarget.get(target);
                        if (table != null) {
                            elementList.add(TableVo.of(table.getHeader(), table.getRows(),
                                    block.getPlacement(), block.getId()));
                        }
                    }
                    case IMAGE_PLACEHOLDER -> {
                        GuidImageVo image = imageByTarget.get(target);
                        if (layout.get("photo") instanceof Map<?, ?> photo) {
                            boolean useOriginal = image != null && !photo.containsKey("src")
                                    && !Boolean.TRUE.equals(photo.get("removed"));
                            byte[] original = useOriginal ? this.guidImageStorage.read(guid.getGuidId(), image) : null;
                            DocumentBlockBoundsVo area = DocumentBlockBoundsVo.imageArea(layout);
                            ImageVo result = BlockPhotoRenderer.render(photo, original, useOriginal ? image.getAlt() : "",
                                    area.getWidth() / DocumentBlockBoundsVo.POINTS_PER_MILLIMETER,
                                    area.getHeight() / DocumentBlockBoundsVo.POINTS_PER_MILLIMETER,
                                    block.getPlacement(), block.getId());
                            if (result != null) elementList.add(result);
                        } else if (image != null) {
                            byte[] png = this.guidImageStorage.read(guid.getGuidId(), image);
                            elementList.add(ImageVo.of(png, image.getAlt(), image.getWidth(), image.getHeight(),
                                    block.getPlacement(), block.getId()));
                        }
                    }
                }
                if (previousSize == elementList.size() && !page.getDesign().isEmpty()) {
                    elementList.add(TextVo.of(getDefaultContent(layout), block.getPlacement(), block.getId()));
                }
            }
            pageList.add(PageVo.of(page.getOrientation(), elementList, pageList.size() + 1, gridRowCount, page.getDesign()));
        }
        return pageList;
    }

    /**
     * 미작성 블록에만 템플릿의 기본 본문과 카드 항목을 순서대로 사용한다.
     * @param block 자유 배치의 블록별 디자인
     * @return 서식과 구분선을 제외한 본문. 직접 저장한 본문과 같을 때만 서식을 재사용한다.
     */
    public static String getDefaultContent(Map<?, ?> block) {
        if (!(block.get("content") instanceof List<?> contentList)) return "";
        List<String> lineList = new ArrayList<>();
        for (Object value : contentList) {
            if (!(value instanceof Map<?, ?> item) || "DIVIDER".equals(item.get("type"))
                    || "AREA".equals(item.get("type"))) continue;
            if ("TEXT".equals(item.get("type"))) {
                lineList.add(Objects.toString(item.get("text"), ""));
                continue;
            }
            List<String> cardList = new ArrayList<>();
            if (item.get("title") instanceof String title && !title.isEmpty()) cardList.add(title);
            if (item.get("items") instanceof List<?> fieldList) {
                for (Object field : fieldList) {
                    if (field instanceof Map<?, ?> entry) {
                        String label = Objects.toString(entry.get("label"), "");
                        String metric = Objects.toString(entry.get("value"), "");
                        if (!label.isEmpty() || !metric.isEmpty()) {
                            cardList.add(label + (label.isEmpty() || metric.isEmpty() ? "" : " ") + metric);
                        }
                    }
                }
            }
            lineList.add(String.join("\n", cardList));
        }
        return String.join("\n", lineList);
    }
}
