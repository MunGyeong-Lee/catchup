package com.moon.catchup.domain.guid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;

/** 가이드 저장과 미리보기에 동일하게 적용할 페이지 디자인 변경을 담는다. */
public final class GuidDesignVo {
    private final Map<Integer, Map<String, Object>> designs;

    /**
     * 원본 페이지 번호별 변경 사항을 초기화한다.
     * @param designs 요청한 페이지에만 적용할 디자인
     */
    private GuidDesignVo(Map<Integer, Map<String, Object>> designs) {
        this.designs = designs;
    }

    /**
     * 바인딩한 페이지별 디자인을 담는다.
     * @param designs 양수 페이지 번호별 디자인. 미지정은 기존 디자인 유지
     * @return 요청 하나에만 사용되는 변경 사항
     */
    public static GuidDesignVo of(Map<Integer, Map<String, Object>> designs) {
        return new GuidDesignVo(designs == null ? Map.of() : Map.copyOf(designs));
    }

    /**
     * 가이드의 저장된 페이지 수와 블록 구성을 유지하며 변경한 페이지만 교체한다.
     * @param structure 현재 그리드 구조
     * @return 검증된 그리드 복사본
     * @throws ApiException 존재하지 않는 페이지나 블록 또는 잘못된 배치가 있는 경우
     */
    public GridTemplateStructureVo apply(GridTemplateStructureVo structure) {
        if (this.designs.isEmpty()) return structure;
        List<GridTemplatePageVo> pageList = new ArrayList<>(structure.getPages());
        this.designs.forEach((number, design) -> {
            if (number < 1 || number > pageList.size()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("designs", "페이지 번호를 확인해 주세요."));
            }
            GridTemplatePageVo page = pageList.get(number - 1);
            Map<String, Object> fields = new HashMap<>(design);
            TemplatePageOrientation orientation = page.getOrientation();
            if (fields.containsKey("orientation")) {
                try {
                    orientation = TemplatePageOrientation.valueOf(String.valueOf(fields.remove("orientation")));
                } catch (IllegalArgumentException exception) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
            }
            if (fields.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
            pageList.set(number - 1, GridTemplatePageVo.of(orientation, page.getBlocks()).withDesign(fields));
        });
        return GridTemplateStructureVo.of(pageList);
    }

    /** @return 변경할 페이지가 없는지 여부 */
    public boolean isEmpty() {
        return this.designs.isEmpty();
    }
}
