package com.moon.catchup.service.guid;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidContentVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.repository.source.SourceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * 새 문서에서 소재를 지정하지 않은 위치에만 본인 사실 후보를 배정한다.
 * <p>등록 순서로 유형마다 최근 3건만 읽고 문항이나 텍스트 블록마다 최대 3건을 남긴다.
 * 선택 해제, 직접 입력, 공고별 선택은 빈 목록이라도 다시 채우지 않는다.
 */
public final class DocumentMaterials {
    private static final Pattern CONTACT = Pattern.compile(
            "(?i)https?://\\S+|\\S+@\\S+|0\\d{1,2}[- ]?\\d{3,4}[- ]?\\d{4}|\\d{6}-[1-4]\\d{6}|주소[:：]|생년월일|연락처|이메일");
    private final SourceRepository sourceRepository;
    private final GuidType guidType;
    private final List<SourceEntity> matchedList;
    private final Map<SourceType, List<SourceEntity>> candidates = new EnumMap<>(SourceType.class);

    /**
     * 한 문서 등록 트랜잭션 안에서만 후보 조회 결과를 공유한다.
     * @param sourceRepository 소유자 범위 저장소
     * @param guidType 문서 유형
     * @param matchIdList 공고 일치 순 후보 ID. 공고를 선택하지 않았으면 null
     */
    public DocumentMaterials(SourceRepository sourceRepository, GuidType guidType, List<Long> matchIdList) {
        this.sourceRepository = sourceRepository;
        this.guidType = guidType;
        if (matchIdList == null || matchIdList.isEmpty()) {
            this.matchedList = matchIdList == null ? null : List.of();
        } else {
            List<SourceEntity> ownedList = sourceRepository.findOwnedSources(new HashSet<>(matchIdList));
            this.matchedList = matchIdList.stream().flatMap(id -> ownedList.stream()
                    .filter(source -> source.getId().equals(id))).toList();
        }
    }

    /**
     * 원래 구조와 직접 입력은 유지하고 미지정 위치에 후보를 연결한다.
     * @param content 검증한 새 문서 설정
     * @return 계획에서 선택할 수 있는 소재를 포함한 문서
     */
    public GuidContentVo assign(GuidContentVo content) {
        if (content instanceof CoverLetterGuidContentVo letter) {
            List<CoverLetterPageVo> pageList = letter.getPages().stream().map(page ->
                    CoverLetterPageVo.of(page.getPageNumber(), page.getQuestion(),
                            this.select(page.getMaterials(), page.getQuestion()), page.getGuidelines(),
                            page.getParagraphs())).toList();
            return CoverLetterGuidContentVo.of(letter.getTemplateStructure(), pageList);
        }
        GridGuidContentVo grid = (GridGuidContentVo) content;
        List<GridGuidPageVo> pageList = new ArrayList<>();
        for (GridGuidPageVo page : grid.getPages()) {
            List<GridTemplateBlockVo> layoutList = grid.getTemplateStructure().getPages()
                    .get(page.getPageNumber() - 1).getBlocks();
            List<GuidBlockVo> blockList = new ArrayList<>();
            for (int index = 0; index < layoutList.size(); index++) {
                GridTemplateBlockVo layout = layoutList.get(index);
                GuidBlockVo block = page.getBlocks().get(index);
                GuidMaterialsVo materials = layout.getType() == TemplateBlockType.TEXT
                        ? this.select(block.getMaterials(), layout.getTitle()) : block.getMaterials();
                blockList.add(GuidBlockVo.of(block.getBlockId(), materials, block.getWritingStyle(), block.getExample()));
            }
            pageList.add(GridGuidPageVo.of(page.getPageNumber(), blockList));
        }
        return GridGuidContentVo.of(grid.getTemplateStructure(), pageList);
    }

    /**
     * 위치별로 허용한 유형을 우선순위대로 순회한다.
     * @param existing 사용자가 지정한 소재
     * @param title 문항이나 블록 제목
     * @return 사용자가 지정한 값 또는 제한된 사실 후보
     */
    private GuidMaterialsVo select(GuidMaterialsVo existing, String title) {
        if (existing != null && this.matchedList == null) return existing;
        String heading = Objects.toString(title, "");
        List<SourceType> typeList = types(this.guidType, heading);
        if (this.matchedList != null) {
            List<Long> matchedIds = this.matchedList.stream().filter(source -> typeList.contains(source.getType()))
                    .filter(source -> eligible(source, heading)).limit(3).map(SourceEntity::getId).toList();
            return GuidMaterialsVo.of(matchedIds, null, existing.getCompanyId(), matchedIds, List.of());
        }
        List<Long> idList = new ArrayList<>();
        for (int rank = 0; rank < 3 && idList.size() < 3; rank++) {
            for (SourceType type : typeList) {
                List<SourceEntity> sourceList = this.candidates.computeIfAbsent(type, key ->
                        this.sourceRepository.findByType(key, PageRequest.of(0, 3, Sort.by("id").descending())).getContent());
                if (rank >= sourceList.size()) continue;
                SourceEntity source = sourceList.get(rank);
                if (eligible(source, heading)) idList.add(source.getId());
                if (idList.size() == 3) break;
            }
        }
        return idList.isEmpty() ? null : GuidMaterialsVo.of(idList, null);
    }

    /**
     * 연락처가 섞인 자료는 건너뛴다. 학업과 교육은 해당 위치에서만, 근무 이력은 그 외 직무 위치에서만 사용한다.
     * @param source 본인 소스
     * @param heading 위치 이름
     * @return 해당 위치에서 사용할 수 있는지 여부
     */
    private static boolean eligible(SourceEntity source, String heading) {
        for (String field : List.of("name", "organization", "role", "description", "title", "contribution",
                "outcome", "technologies")) {
            if (CONTACT.matcher(Objects.toString(source.getDetails().get(field), "")).find()) return false;
        }
        if (source.getType() != SourceType.CAREER_HISTORY) return true;
        String history = Objects.toString(source.getDetails().get("historyType"), "");
        return heading.contains("학력") || heading.contains("교육")
                ? List.of("STUDY", "TRAINING").contains(history) : "WORK".equals(history);
    }

    /**
     * 전문 항목은 해당 유형으로 좁히고 범용 항목은 문서별로 우선순위를 정한다.
     * @param type 문서 유형
     * @param title 위치 제목
     * @return 순서가 있는 사실 유형 목록
     */
    public static List<SourceType> types(GuidType type, String title) {
        if (title.matches(".*(연락처|인적|사진|주소|이메일|생년월일|전화번호).*")) return List.of();
        if (title.contains("자격증")) return List.of(SourceType.CERTIFICATION);
        if (title.contains("학력") || title.contains("교육") || title.contains("경력 요약")) {
            return List.of(SourceType.CAREER_HISTORY);
        }
        if (title.contains("프로젝트") || title.contains("경험") || title.contains("문제 해결")) {
            return List.of(SourceType.EXPERIENCE);
        }
        return switch (type) {
            case RESUME -> List.of(SourceType.CAREER_HISTORY, SourceType.EXPERIENCE, SourceType.CERTIFICATION);
            case CAREER_DESCRIPTION -> List.of(SourceType.CAREER_HISTORY, SourceType.EXPERIENCE);
            case COVER_LETTER, PORTFOLIO -> List.of(SourceType.EXPERIENCE, SourceType.CAREER_HISTORY);
        };
    }
}
