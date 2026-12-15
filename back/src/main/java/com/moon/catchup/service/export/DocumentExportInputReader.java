package com.moon.catchup.service.export;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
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
 * 저장하지 않은 본문·표·이미지는 생략하고 저장한 빈 문자열, 공백, 줄바꿈과 빈 페이지는 유지한다.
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
        GuidEntity guid = this.guidRepository.findForShareByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        Map<Target, String> bodyByTarget = new HashMap<>();
        for (GuidBodyVo body : GuidBodyVo.restoreList(guid.getContent())) {
            bodyByTarget.put(new Target(body.getPageNumber(), body.getTargetId()), body.getText());
        }
        List<PageVo> pageList = guid.getGuidType() == GuidType.COVER_LETTER
                ? this.getParagraphPages(guid, bodyByTarget) : this.getGridPages(guid, bodyByTarget);
        return DocumentExportInputVo.of(guid.getTitle(), pageList);
    }

    /**
     * 자기소개서의 저장된 문단을 방향과 격자 지정 없이 배치한다.
     *
     * @param guid 잠근 자기소개서
     * @param bodyByTarget 페이지와 문단별 저장 본문
     * @return 복사본 순서의 페이지 목록
     */
    private List<PageVo> getParagraphPages(GuidEntity guid, Map<Target, String> bodyByTarget) {
        ParagraphTemplateStructureVo structure = ParagraphTemplateStructureVo.from(
                (Map<?, ?>) guid.getContent().get("templateStructure"));
        List<PageVo> pageList = new ArrayList<>();
        for (ParagraphTemplatePageVo page : structure.getPages()) {
            List<ElementVo> elementList = new ArrayList<>();
            for (int paragraphId : page.getParagraphIds()) {
                String text = bodyByTarget.get(new Target(pageList.size() + 1, paragraphId));
                if (text != null) {
                    elementList.add(TextVo.of(text, null));
                }
            }
            pageList.add(PageVo.of(null, elementList));
        }
        return pageList;
    }

    /**
     * 그리드 각 블록에 같은 페이지의 저장 자료를 연결하고 등록된 PNG 사본을 읽는다.
     *
     * @param guid 잠근 그리드 가이드
     * @param bodyByTarget 페이지와 블록별 저장 본문
     * @return 방향과 블록 배치를 보존한 페이지 목록
     * @throws ApiException 참조한 PNG를 읽을 수 없는 경우
     */
    private List<PageVo> getGridPages(GuidEntity guid, Map<Target, String> bodyByTarget) {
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
        for (GridTemplatePageVo page : grid.getTemplateStructure().getPages()) {
            List<ElementVo> elementList = new ArrayList<>();
            for (GridTemplateBlockVo block : page.getBlocks()) {
                Target target = new Target(pageList.size() + 1, block.getId());
                switch (block.getType()) {
                    case TEXT -> {
                        String text = bodyByTarget.get(target);
                        if (text != null) {
                            elementList.add(TextVo.of(text, block.getPlacement()));
                        }
                    }
                    case TABLE -> {
                        GuidTableVo table = tableByTarget.get(target);
                        if (table != null) {
                            elementList.add(TableVo.of(table.getHeader(), table.getRows(), block.getPlacement()));
                        }
                    }
                    case IMAGE_PLACEHOLDER -> {
                        GuidImageVo image = imageByTarget.get(target);
                        if (image != null) {
                            byte[] png = this.guidImageStorage.read(guid.getGuidId(), image);
                            elementList.add(ImageVo.of(png, image.getAlt(), image.getWidth(), image.getHeight(),
                                    block.getPlacement()));
                        }
                    }
                }
            }
            pageList.add(PageVo.of(page.getOrientation(), elementList));
        }
        return pageList;
    }
}
