package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 검토한 회사와 중복 없는 변경 위치 및 추천 선택을 고정한다. */
@Getter
public final class CompanyChangeVo {
    private final Instant updatedAt;
    private final Long previousCompanyId;
    private final Long companyId;
    private final List<String> positions;
    private final List<Long> accepted;
    private final List<Long> excluded;

    private CompanyChangeVo(Instant updatedAt, Long previousCompanyId, Long companyId,
                            List<String> positions, List<Long> accepted, List<Long> excluded) {
        this.updatedAt = updatedAt;
        this.previousCompanyId = previousCompanyId;
        this.companyId = companyId;
        this.positions = positions;
        this.accepted = accepted;
        this.excluded = excluded;
    }

    /**
     * 같은 회사, 중복 위치와 충돌하는 추천 선택을 거절한다.
     * @param updatedAt 사본 기준 시각
     * @param previousCompanyId 기존 회사 또는 미연결이면 null
     * @param companyId 새 지원회사
     * @param positions 잠금을 해제한 위치
     * @param accepted 수락한 추천
     * @param excluded 제외한 추천
     * @return 검토한 변경
     * @throws ApiException 변경 위치나 선택이 유효하지 않은 경우
     */
    public static CompanyChangeVo of(Instant updatedAt, Long previousCompanyId, Long companyId,
                                     List<String> positions, List<Long> accepted, List<Long> excluded) {
        if (companyId.equals(previousCompanyId) || positions.isEmpty() || positions.size() != new HashSet<>(positions).size()
                || accepted.size() != new HashSet<>(accepted).size() || excluded.size() != new HashSet<>(excluded).size()
                || !Collections.disjoint(accepted, excluded)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return new CompanyChangeVo(updatedAt, previousCompanyId, companyId,
                List.copyOf(positions), List.copyOf(accepted), List.copyOf(excluded));
    }
}
